# Unit checks of drift-read's own functions (loaded as a module, the host planted by hand). argv: <drift-read> <check>. Prints OK, or exits 1 with why.
import importlib.machinery, importlib.util, sys, types, json, io, os, contextlib, signal

NS = types.SimpleNamespace
sys.dont_write_bytecode = True  # loading drift-read must not drop a __pycache__ into ops/v2
loader = importlib.machinery.SourceFileLoader("drift_read", sys.argv[1])
m = importlib.util.module_from_spec(importlib.util.spec_from_loader("drift_read", loader))
loader.exec_module(m)


def R(rc=0, out="", err=""):
    return NS(returncode=rc, stdout=out, stderr=err)


def plant_run(*answers):
    seq = list(answers)
    m.run = lambda argv, stdin=None: seq.pop(0) if len(seq) > 1 else seq[0]
    m.tool = lambda name: "/usr/bin/" + name


def raises(exc, f, *a):
    try:
        f(*a)
    except exc:
        return
    except Exception as e:
        raise AssertionError("raised %s: %s, not %s" % (type(e).__name__, e, exc.__name__))
    raise AssertionError("did not raise %s" % exc.__name__)


def eq(got, want, what=""):
    assert got == want, "%s: got %r, want %r" % (what, got, want)


def subject_given_ids_reads_no_passwd():
    m.read_text = lambda p: (_ for _ in ()).throw(AssertionError("passwd read"))
    s = m.Subject(m.AETHER, "ghost", (7, 8))
    eq((s.uid, s.gid), (7, 8))


def abstract_sockets_failure_is_unread():
    plant_run(R(1, "Netid\n", ""))
    raises(m.Unread, m.abstract_sockets)


def as_uid_access_any_failure_is_unread():
    s = m.Subject(m.AETHER, "ghost", (7, 8))
    ok = json.dumps({"w": [], "x": []})
    for answer in (R(1, ok, ""), R(0, ok, "boom"), R(0, "not json", "")):
        plant_run(answer)
        raises(m.Unread, m.as_uid_access, s, [], [])


def caps_of_failure_is_unread():
    for answer in (R(1, "", ""), R(0, "", "boom")):
        plant_run(answer)
        raises(m.Unread, m.caps_of, "/usr")


def counted_refusals_without_refusals_notes_nothing():
    o = m.Obs()
    m.counted_refusals(o)
    eq(o.notes, [])
    o.refused.add("/x")
    m.counted_refusals(o)
    eq(len(o.notes), 1)


def find_as_failures_are_unread():
    s = m.Subject(m.AETHER, "ghost", (7, 8))
    m.p = lambda path: path
    for answer in (R(2, "", ""), R(1, "", ""), R(0, "", "find: odd complaint\n"), R(1, "", "find: odd complaint\n")):
        plant_run(answer)
        raises(m.Unread, m.find_as, m.Obs(), s, "/x")
    plant_run(R(1, "", "find: '/x/d': Permission denied\n"))
    o = m.Obs()
    m.find_as(o, s, "/x")
    eq(len(o.refused), 1)


def find_complaints_keeps_other_lines():
    eq(m.find_complaints("find: odd complaint\nfind: '/x/d': Permission denied\n\n"), ["find: odd complaint"])


def gate_paths_listing_unreadable_is_unread_and_entries_are_named():
    m.present = lambda p, k="stat": True
    m.host_read = lambda p, k="file": m.Got(m.UNREADABLE, None, None, "no")
    raises(m.Unread, m.gate_paths, m.Obs())
    m.host_read = lambda p, k="file": m.Got(m.READ, ["a", "b"], None, "")
    out = m.gate_paths(m.Obs())
    assert m.GATE_DIR + "/a" in out and m.GATE_DIR + "/b" in out, sorted(out)


def groups_map_a_malformed_line_is_unread_never_skipped():
    for text in ("bad\n", "wheel:x:abc:\n", "short:x\n", "+:::\n", "-g\n", "a:x:5:\na:x:6:\n"):
        m.read_text = lambda p, t=text: t
        raises(m.Unread, m.groups_map)


def groups_map_the_first_group_of_a_gid_answers_it_and_blank_and_comment_lines_are_skipped():
    m.read_text = lambda p: "\n# note\n  \nfirst:x:5:\nsecond:x:5:\nok:x:6:\n"
    eq(m.groups_map(), {5: "first", 6: "ok"})


def id_field_reads_what_strtoul_reads_and_nothing_else():
    eq([m.id_field("p", 1, t) for t in ("3000", "+3000", " 3000", "\t+7")], [3000, 3000, 3000, 7])
    for text in ("", "abc", "3000x", "-1", "+", "++3", "\u00b2", "1_0", "0x10"):
        raises(m.Unread, m.id_field, "p", 1, text)


def passwd_records_every_form_is_parsed_or_unread():
    m.read_text = lambda p: "# c\n\nroot:x:0:0::/root:/bin/sh\nbob:x:+5:6::/h:/bin/sh\n"
    eq(m.passwd_records(), [("root", 0, 0), ("bob", 5, 6)])
    for text in ("+bob:::::::\n", "-bob\n", "bob:x:5\n", "bob:x:a:6::/h:/s\n", ":x:5:6::/h:/s\n", "bob:x:5:6::/h:/s\nbob:x:7:8::/h:/s\n"):
        m.read_text = lambda p, t=text: t
        raises(m.Unread, m.passwd_records)


def subject_reads_only_its_own_line_and_the_first_one_of_the_name():
    m.read_text = lambda p: "+@ng:::::::\ntemper:x:7:8::/h:/s\ntemper:x:9:9::/h:/s\n"
    s = m.Subject("temper", "temper")
    eq((s.uid, s.gid), (7, 8))
    m.read_text = lambda p: "temper:x:abc:8::/h:/s\n"
    raises(m.Refused, m.Subject, "temper", "temper")


def view_identity_is_the_uid_every_name_of_it_is_one_principal():
    m.read_text = lambda p: ("root:x:0:0::/r:/s\ntoor:x:0:0::/r:/s\ntemper:x:2001:2001::/h:/s\nsvc:x:2001:5::/h:/s\nroot2:x:9:9::/h:/s\n"
                             if p == "/etc/passwd" else "docker:x:7:svc,ghost\n")
    m.getent = lambda db, key: None
    v = m.View(None, {0: "root", 2001: "temper"})
    eq([v.canon(n) for n in ("root", "toor", "temper", "svc", "root2", "ghost")], ["root", "root", "temper", "temper", "root2", "ghost"])
    eq(v.aliases(), [("svc", 2001, "temper"), ("toor", 0, "root")])
    eq((v.principal("#0"), v.principal("#2001"), v.principal("#9"), v.principal("#77"), v.principal("svc")), ("root", "temper", "root2", "#77", "temper"))
    eq((v.holders(7), v.holders(5), v.gids_of("svc"), v.gids_of("ghost")), (["ghost", "temper"], ["temper"], {5, 7}, {7}))


def view_a_name_root_of_another_uid_is_never_the_privileged_root():
    m.read_text = lambda p: "root:x:5:5::/r:/s\ntoor:x:0:0::/r:/s\n" if p == "/etc/passwd" else ""
    m.getent = lambda db, key: None
    v = m.View(None, {0: "root", 2001: "temper"})
    eq((v.canon("root"), v.canon("toor")), ("uid:5", "root"))
    eq(v.aliases(), [("toor", 0, "root")])


def host_read_a_fifo_is_refused_before_it_is_opened():
    import tempfile
    d = tempfile.mkdtemp()
    os.mkfifo(d + "/f")
    m.ROOT = ""
    signal.signal(signal.SIGALRM, lambda *a: (_ for _ in ()).throw(AssertionError("host_read blocked on a FIFO")))
    signal.alarm(10)
    for kind in ("file", "nofollow"):
        got = m.host_read(d + "/f", kind)
        eq((got.state, got.why), (m.UNREADABLE, "not a regular file"))
    signal.alarm(0)


def collect_an_unforeseen_exception_of_a_reader_is_that_classs_unread_and_the_others_are_read():
    m.search_space = lambda: ([], [])
    m.READERS = {c: (lambda ctx: (_ for _ in ()).throw(RuntimeError("boom"))) if c == m.CLASSES[0] else (lambda ctx: m.Obs()) for c in m.CLASSES}
    _, _, results = m.collect(None, False, {}, None, None)
    eq(results[m.CLASSES[0]].unread, ["RuntimeError: boom"])
    eq([results[c].unread for c in m.CLASSES[1:]], [[] for _ in m.CLASSES[1:]])


def plant_ledger(text):
    """The ledger answers `text`; the ledger grammar is the repo copy of ledger_form.py, handed through the checked-source reader's seam (`trusted`)."""
    src = open(os.path.join(os.path.dirname(os.path.abspath(sys.argv[1])), "ledger_form.py")).read()
    m.trusted = lambda p: src if p == m.LEDGER_FORM else None
    m.need = lambda p, kind="file": m.Got(m.READ, text.encode(), None, "")


def six_field_line(rows="a" * 32, terms="b" * 32, rev="pin"):
    return "2026-12-01T00:00:00Z first-act %s %s %s %s\n" % (rows, terms, rev, "c" * 40)


def ledger_rules_a_line_not_of_the_six_field_form_is_unread():
    m.md5_nofollow = lambda p: "a" * 32
    ok = six_field_line()
    for text in ("", "\n  \n", "a b c\n", ok.rstrip("\n"), ok[:-1] + "d\n", "older " + ok, ok.replace(" pin ", " pin x "),
                 "2026-12-01T00:00:00Z first-act %s %s %s pin deadbeef\n" % ("a" * 32, "b" * 32, "b" * 32), six_field_line() + "\n",
                 "no good line\n" + ok, ok + "no good line\n" + ok):  # C-V245-R1 F4: a bad line anywhere, not only the last, is unread
        plant_ledger(text)
        raises(m.Unread, m.ledger_rules, m.Obs(), "pin", False)


def ledger_rules_the_last_line_governs_and_the_six_field_line_is_the_form():
    m.md5_nofollow = lambda p: {m.INPUTS[0]: "a" * 32, m.INPUTS[1]: "b" * 32}[p]
    plant_ledger(six_field_line(rev="older") + six_field_line(rev="old") + six_field_line(rev="pin"))
    m.ledger_rules(m.Obs(), "pin", False)
    plant_ledger(six_field_line(rev="pin") + six_field_line(rev="other"))
    try:
        m.ledger_rules(m.Obs(), "pin", False)
    except m.Refused as e:
        assert "other" in str(e) and "pin" in str(e), "refusal names neither revision: %s" % e
    else:
        raise AssertionError("an older line's revision governed instead of the last line's")


def ledger_rules_an_installed_input_whose_md5_is_not_the_ledgers_is_refused_naming_it():
    plant_ledger(six_field_line())
    want = {m.INPUTS[0]: "a" * 32, m.INPUTS[1]: "b" * 32}
    m.md5_nofollow = lambda p: want[p]
    m.ledger_rules(m.Obs(), "pin", True)  # every input matches: no refusal
    for bad in m.INPUTS:
        m.md5_nofollow = lambda p, b=bad: "other" if p == b else want[p]
        try:
            m.ledger_rules(m.Obs(), "pin", True)
        except m.Refused as e:
            assert bad in str(e), "refusal does not name %s: %s" % (bad, e)
        else:
            raise AssertionError("did not refuse a changed %s" % bad)


def load_baseline_without_classes_object_is_refused():
    for text in ('{"classes": [], "stage": {}}', '{"classes": {}, "stage": []}', '{"stage": {}}'):
        m.trusted = lambda p, t=text: t
        raises(m.Refused, m.load_baseline)


def main_without_drift_root_keeps_the_host():
    os.environ.pop("DRIFT_ROOT", None)
    m.compare = lambda: 99
    eq(m.main(["drift-read"]), 99)
    eq(m.ROOT, "")


def pids_of_asks_only_numeric_names():
    asked = []
    m.need = lambda p, k="file": NS(data=["self", "12", "thread-self", "7"])
    m.proc_status = lambda n: asked.append(n) or {"Uid": ["5", "5"]}
    found = m.pids_of(NS(uid=5))
    eq(asked, ["7", "12"])
    eq(sorted(found), ["12", "7"])


def polkit_or_unions_every_alternative():
    eq(m.polkit_who('subject.user == "a" || subject.user == "b"'), frozenset([("u", "a"), ("u", "b")]))
    eq(m.polkit_who('subject.user == "a" || subject.isInGroup("g")'), frozenset([("u", "a"), ("g", "g")]))


def polkit_unknown_atom_is_unread():
    for cond in ("isAdmin(subject)", 'subject.user.match(/^a/)', "x in y", "flag", 'subject.user == "a" && isAdmin(subject) && more()'):
        raises(m.Unread, m.polkit_who, cond)
    eq(m.polkit_who('action.id == "org.x"'), None)


def polkit_half_closed_parenthesis_is_unread():
    raises(m.Unread, m.polkit_who, '(subject.isInGroup("wheel")')
    raises(m.Unread, m.polkit_who, '(subject.user == "a""')  # never closes (the last quote opens a string): not the user a
    eq(m.polkit_who('(subject.isInGroup("wheel"))'), frozenset([("g", "wheel")]))


def polkit_result_used_in_a_form_it_cannot_follow_is_unread():
    raises(m.Unread, m.polkit_returns, "r", "var x = polkit.Result.YES; return x;")
    eq(m.polkit_returns("r", "return polkit.Result.YES;"), [("YES", [])])


def proc_status_unreadable_is_unread_absent_is_none():
    m.host_read = lambda p, k="file": m.Got(m.UNREADABLE, None, None, "no")
    raises(m.Unread, m.proc_status, "12")
    m.host_read = lambda p, k="file": m.Got(m.ABSENT, None, None, "gone")
    eq(m.proc_status("12"), None)


def reach_units_without_unit_files_runs_nothing_as_aether():
    m.units = lambda: []
    m.chain_hits = lambda *a, **k: (_ for _ in ()).throw(AssertionError("chain_hits (a program as aether) called"))
    m.reach_units(m.Edges(), NS(uid=2002, aether={"aether"}, gid=2002))


def run_user_key_names_a_run_user_path():
    eq(m.run_user_key("/run/user/1000/bus"), "runuser:1000:bus")
    eq(m.run_user_key("/run/user/1000"), "runuser:1000:")
    eq(m.run_user_key("/etc/x"), None)


def trusted_rootless_expects_root_ownership():
    m.ROOT = ""
    m.host_read = lambda p, k="file": m.Got(m.READ, b"x", NS(st_uid=0, st_mode=0o100644), "")
    eq(m.trusted("/x"), "x")


def unp_leaves_a_path_outside_the_root():
    m.ROOT = "/fake"
    eq(m.unp("/fake/etc/x"), "/etc/x")
    eq(m.unp("/other/x"), "/other/x")


ACCOUNT = ["aether", "x", "2002", "2002", "", "/home/aether", "/usr/sbin/nologin"]


def getent_answers_the_first_record_none_for_status_2_unread_otherwise():
    plant_run(R(2, "", ""))
    eq(m.getent("passwd", "x"), None)
    plant_run(R(0, "a:1\nb:2\n", ""))
    eq(m.getent("passwd", "x"), "a:1")
    for answer in (R(1, "", "boom"), R(0, "  \n", "")):
        plant_run(answer)
        raises(m.Unread, m.getent, "passwd", "x")


def plant_empty_cron():
    m.present = lambda p, k="stat": False
    m.host_read = lambda p, k="file": m.Got(m.ABSENT, None, None, "gone")


def timer_findings_atq_failure_is_unread():
    plant_empty_cron()
    plant_run(R(1, "", ""))
    raises(m.Unread, m.timer_findings, "aether")
    plant_run(R(0, "5\tdate\ta aether\n6\tdate\ta other\n", ""))
    eq(m.timer_findings("aether"), ["timers: at job 5 of aether"])


def read_d6_without_a_pid_or_pkaction_is_unread():
    m.pids_of = lambda s: {}
    plant_run(R(0, "some.action\n", ""))
    raises(m.Unread, m.read_d6, {"subject": NS(user="u", uid=5)})
    m.pids_of = lambda s: {"7": {}}
    plant_run(R(1, "", ""))
    raises(m.Unread, m.read_d6, {"subject": NS(user="u", uid=5)})


def read_d7_failing_passwd_or_loginctl_is_unread():
    m.present = lambda p, k="stat": False
    for answer in (R(1, "", ""), R(0, "u\n", "")):
        plant_run(answer)
        raises(m.Unread, m.read_d7, {"subject": NS(user="u", uid=5)})
    plant_run(R(0, "u L 2024\n", ""), R(1, "", ""))
    raises(m.Unread, m.read_d7, {"subject": NS(user="u", uid=5)})


def take_pins_a_stage_rev_only_when_given():
    m.Subject = lambda role, user: NS(gid=1, user=user)
    m.collect = lambda *a: (0, 0, {c: m.Obs() for c in m.CLASSES})
    m.groups_map = lambda: {}
    for rev, want in ((None, False), ("", False), ("abc", True)):
        buf = io.StringIO()
        with contextlib.redirect_stdout(buf):
            m.take("scratch", rev)
        eq("rev" in json.loads(buf.getvalue())["stage"], want, "rev=%r" % (rev,))


def caps_of_names_the_file_before_equals_or_the_last_word():
    plant_run(R(0, "/usr/bin/ping = cap_net_raw+ep\n/usr/bin/x cap_chown+ep\nnospace\n", ""))
    eq(m.caps_of("/usr"), {"/usr/bin/ping": "cap_net_raw+ep", "/usr/bin/x": "cap_chown+ep"})


def owner_mount_is_the_longest_mount_holding_the_path():
    mounts = [("/", "ext4"), ("/a", "tmpfs"), ("/a/b", "nfs")]
    eq(m.owner_mount("/a/b/c", mounts), ("/a/b", "nfs"))
    eq(m.owner_mount("/a/x", mounts), ("/a", "tmpfs"))
    eq(m.owner_mount("/q", mounts), ("/", "ext4"))
    eq(m.owner_mount("/q", []), ("", ""))


def abstract_sockets_lists_only_the_at_names():
    plant_run(R(0, "Netid State\nu_str LISTEN 0 4 @abs 5 * 0\nu_str LISTEN 0 4 /run/x 5 * 0\nshort 1\n", ""))
    eq(m.abstract_sockets(), {"abstract @abs"})


def read_d2_fails_on_a_sudo_error_but_not_on_the_two_answers():
    s = NS(user="u", drop=lambda *a: list(a))
    plant_run(R(1, "", "boom"))
    raises(m.Unread, m.read_d2, {"subject": s})
    for text in ("User u is not allowed to run sudo on h.", "sudo: a password is required"):
        plant_run(R(1, "", text))
        eq(m.read_d2({"subject": s}).keys, set())


def plant_pid_ns(first, second=None):
    m.need = lambda p, k="file": m.Got(m.READ, "user:[1]", None, "")
    m.pids_of = lambda s: {"7": {"CapEff": ["0"]}}
    m.host_read = lambda p, k="file": first


def read_d8_gone_pid_is_skipped_unreadable_is_unread():
    plant_pid_ns(m.Got(m.ABSENT, None, None, "gone"))
    o = m.read_d8({"subject": NS(uid=5)})
    eq((o.unread, o.rules, o.notes), ([], [], []))
    plant_pid_ns(m.Got(m.UNREADABLE, None, None, "denied"))
    o = m.read_d8({"subject": NS(uid=5)})
    eq(len(o.unread), 1, "unread")
    eq(o.notes, [])


def resolve_skips_dot_and_goes_up_on_dotdot_and_unreadable_is_unread():
    m.host_read = lambda p, k="file": m.Got(m.ABSENT, None, None, "gone")
    eq(m.resolve("/a/./b"), "/a/b")
    eq(m.resolve("/a/b/../c"), "/a/c")
    m.host_read = lambda p, k="file": m.Got(m.UNREADABLE, None, None, "denied")
    raises(m.Unread, m.resolve, "/a")


def read_d11_ss_failure_is_unread():
    plant_run(R(1, "", ""))
    raises(m.Unread, m.read_d11, {})


def read_d12_gone_pid_is_skipped():
    m.pids_of = lambda s: {"7": {}}
    m.need_unless_gone = lambda p, k="file": None
    m.timer_findings = lambda u: []
    o = m.read_d12({"subject": NS(user="u", uid=5), "baseline": {}})
    eq(o.rules, [])


def shown_names_anyone_group_and_user():
    eq((m.shown(m.ANYONE), m.shown("g:docker"), m.shown("u:root")), ("anyone", "group docker", "root"))


def edges_add_keeps_no_self_edge_and_no_duplicate():
    e = m.Edges()
    e.add("u:a", "u:a", "p")
    e.add("u:a", "u:b", "p")
    e.add("u:a", "u:b", "p")
    e.add("u:a", "u:b", "q")
    eq(e.table["u:a"], [("u:b", "p"), ("u:b", "q")])


def plant_view(getent_answer, group="", passwd=None):
    m.read_text = lambda p: "root:x:0:0::/:/bin/sh\n" if p == "/etc/passwd" else (group if p == "/etc/group" else "")
    m.getent = lambda db, key: getent_answer if db == "group" else passwd


def view_adds_the_getent_name_of_the_uid_to_aether():
    plant_view(None, passwd="alias:x:2002:2002::/h:/bin/false")
    v = m.View(ACCOUNT)
    eq((v.canon("alias"), v.canon("root")), (m.AETHER, "root"))


def view_members_of_a_group_no_source_has_is_empty():
    plant_view(None)
    eq(m.View(ACCOUNT).members("nogroup"), [])


def reach_groups_a_user_whose_primary_group_is_in_the_table_holds_it():
    m.pids_of = lambda s: {}
    plant_run(R(0, "2002\n", ""))
    v = NS(users={"bob": (5, 7)}, uid=2002, gid=2002, canon=lambda n: n, holders=lambda g: ["bob"] if g == 7 else [])
    e = m.Edges()
    m.reach_groups(e, v, NS(), {7: "docker"}, frozenset())
    eq([(d, t) for d, t in e.table["u:bob"]], [("g:docker", "holds group docker (gid 7), which reaches temper or root")])


def reach_sudo_never_asks_for_root():
    asked = []
    m.sudo_rules = lambda name: asked.append(name) or []
    v = NS(users={"root": (0, 0), "bob": (5, 5)}, canon=lambda n: n, uid_of=lambda n: {"root": 0, "bob": 5}.get(n))
    m.reach_sudo(m.Obs(), m.Edges(), v, NS(), {}, frozenset())
    eq(asked, ["bob"])


def sudo_rules_blank_lines_are_skipped_and_a_bare_line_in_the_rules_is_unread():
    head = "Matching Defaults entries for u on h:\n    env_reset\n\nUser u may run the following commands on h:\n"
    plant_run(R(0, head + "\n    (root) NOPASSWD: ALL\n\n", ""))
    eq(m.sudo_rules("u"), [("root", "(root) NOPASSWD: ALL")])
    plant_run(R(0, head + "    garbage line\n", ""))
    raises(m.Unread, m.sudo_rules, "u")


def polkit_split_leaves_operators_and_parentheses_inside_strings():
    eq(m.polkit_split('subject.user == "a||b" || x', "||"), ['subject.user == "a||b" ', " x"])
    eq(m.polkit_split('"a(" || "b"', "||"), ['"a(" ', ' "b"'])
    eq(m.polkit_split("'a\\'||b' || x", "||"), ["'a\\'||b' ", " x"])


def polkit_wrapped_ignores_parentheses_inside_strings():
    eq(m.polkit_wrapped('("a)")'), True)
    eq(m.polkit_wrapped("(a) || (b)"), False)
    eq(m.polkit_wrapped("a"), False)


def polkit_returns_a_block_closed_without_a_semicolon_leaves_no_condition_behind():
    code = 'if (subject.user == "a") { return polkit.Result.YES }\nreturn polkit.Result.NO;'
    eq(m.polkit_returns("r", code), [("YES", ['subject.user == "a"']), ("NO", [])])
    eq(m.polkit_returns("r", 'if (subject.user == "a") return polkit.Result.YES; return polkit.Result.NO;'),
       [("YES", ['subject.user == "a"']), ("NO", [])])


def polkit_returns_a_brace_in_a_string_is_not_a_block_edge():
    code = 'if (subject.user == "a") { var s = "}"; return polkit.Result.YES; }'
    eq(m.polkit_returns("r", code), [("YES", ['subject.user == "a"'])])


def polkit_returns_a_closing_brace_ends_the_single_statements_open_inside_its_block():
    one = 'if (subject.user == "a") { if (x) return polkit.Result.NO }\nreturn polkit.Result.YES;'
    eq(m.polkit_returns("r", one), [("NO", ['subject.user == "a"', "x"]), ("YES", [])])
    two = 'if (subject.user == "a") { if (x) f(); else return polkit.Result.NO }\nreturn polkit.Result.YES;'
    eq(m.polkit_returns("r", two), [("NO", ['subject.user == "a"']), ("YES", [])])


def timer_findings_unreadable_cron_dir_or_file_is_unread():
    m.present = lambda p, k="stat": False
    m.host_read = lambda p, k="file": m.Got(m.UNREADABLE if k == "list" else m.ABSENT, None, None, "denied")
    raises(m.Unread, m.timer_findings, "aether")
    m.host_read = lambda p, k="file": m.Got(m.UNREADABLE if k == "file" else m.ABSENT, None, None, "denied")
    raises(m.Unread, m.timer_findings, "aether")


def polkit_returns_a_compound_statement_as_a_braceless_body_is_unread():
    for code in ('if (subject.user == "a") if (x) { return polkit.Result.YES; }\nreturn polkit.Result.NO;',
                 'if (subject.user == "a") while (x) { return polkit.Result.YES; }\nreturn polkit.Result.NO;',
                 'if (subject.user == "o") if (x) { f(); } else { return polkit.Result.YES; }\nreturn polkit.Result.NO;',
                 'if (subject.user == "a") x = {k: 1};\nreturn polkit.Result.YES;'):
        raises(m.Unread, m.polkit_returns, "r", code)


def polkit_returns_an_object_literal_as_the_braceless_body_of_an_else_is_unread():
    raises(m.Unread, m.polkit_returns, "r", 'if (subject.user == "a") f();\nelse x = {k: 1};\nreturn polkit.Result.YES;')


def polkit_returns_an_else_ends_the_braceless_statement_before_it_with_no_semicolon():
    eq(m.polkit_returns("r", 'if (subject.user == "a") return polkit.Result.NO\nelse return polkit.Result.YES\n'),
       [("NO", ['subject.user == "a"']), ("YES", [])])
    eq(m.polkit_returns("r", 'if (subject.user == "a") return polkit.Result.YES\nelse return polkit.Result.NO\nreturn polkit.Result.NO;'),
       [("YES", ['subject.user == "a"']), ("NO", []), ("NO", [])])


def polkit_returns_a_parenthesis_in_a_string_of_the_condition_does_not_close_it():
    eq(m.polkit_returns("r", 'if (subject.user == ")") return polkit.Result.YES;\nreturn polkit.Result.NO;'),
       [("YES", ['subject.user == ")"']), ("NO", [])])


def polkit_returns_a_template_literal_is_unread():
    raises(m.Unread, m.polkit_returns, "r", 'var t = `}`; if (subject.user == "a") { return polkit.Result.YES; }')


def polkit_wrapped_an_escaped_quote_does_not_end_the_string():
    eq(m.polkit_wrapped('("a\\")")'), True)
    eq(m.polkit_wrapped('("a\\")") || ("b")'), False)


def run_a_timeout_is_unread():
    def late(*a, **k):
        raise m.subprocess.TimeoutExpired("x", 1)
    m.subprocess.run = late
    raises(m.Unread, m.run, ["/bin/x"])


def read_d5_a_gone_file_is_skipped_and_caps_on_a_skipped_mount_are_not_read():
    m.need_unless_gone = lambda p, k="file": None
    m.caps_of = lambda mp: {}
    plant_run(R(0, "/a/gone\n", ""))
    eq(m.read_d5({"walked": [("/a", "ext4")], "skipped": []}).keys, set())
    m.need_unless_gone = lambda p, k="file": NS(st=NS(st_mode=0o104755))
    m.caps_of = lambda mp: {"/s/x": "cap_a", "/a/y": "cap_b"}
    plant_run(R(0, "", ""))
    eq(m.read_d5({"walked": [("/a", "ext4")], "skipped": [("/s", "tmpfs")]}).keys, {"/a/y mode=4755 caps=cap_b"})


def host_read_a_device_is_unreadable():
    eq(m.host_read("/dev/null").state, m.UNREADABLE)


def view_group_file_lines_without_a_numeric_gid_are_unread_never_skipped():
    for text in ("short\n", "bad:x:nan:\n"):
        plant_view(None, text)
        raises(m.Unread, m.View, ACCOUNT)
    plant_view(None, "ok:x:5:u\n")
    eq(set(m.View(ACCOUNT).groups), {"ok"})


def read_d11_short_lines_and_headers_are_skipped():
    plant_run(R(0, "Netid State\nLISTEN 0 4 0.0.0.0:22 users\nshort 1\n", ""))
    eq(m.read_d11({}).keys, {"tcp 0.0.0.0:22", "unix users"})


def units_without_any_unit_asks_for_no_properties():
    m.UNIT_CACHE.clear()
    plant_run(R(0, "", ""), R(1, "", ""))
    eq(m.units(), [])


def view_group_malformed_getent_record_is_unread():
    for record in ("g:x", "g:x:abc:"):
        plant_view(record)
        raises(m.Unread, m.View(ACCOUNT).group, "nogroup")


def polkit_who_a_conjunction_admits_what_its_narrowest_user_term_admits():
    eq(m.polkit_who('subject.user == "a" && subject.active'), frozenset([("u", "a")]))
    eq(m.polkit_who('subject.user == "a" && subject.user == "b"'), frozenset())
    eq(m.polkit_who('subject.isInGroup("g") && subject.local'), frozenset([("g", "g")]))
    eq(m.polkit_who('subject.isInGroup("g") && subject.user == "a"'), frozenset([("u", "a")]))
    eq(m.polkit_who('action.id == "x" && subject.local'), None)


def polkit_who_a_neutral_alternative_admits_everyone():
    eq(m.polkit_who('subject.user == "a" || action.id == "x"'), None)


def sudo_rules_a_defaults_heading_ends_the_rules_section():
    plant_run(R(0, "User u may run the following commands on h:\n    (root) ALL\nMatching Defaults entries for u on h:\n    env_reset\n", ""))
    eq(m.sudo_rules("u"), [("root", "(root) ALL")])


def compare_names_the_held_back_names_only_when_there_are_some():
    m.load_baseline = lambda: ({}, {}, None)
    m.Subject = lambda a, b: NS(user="temper", uid=1)
    m.collect = lambda *a: ([], [], {c: m.Obs() for c in m.CLASSES})
    m.judge = lambda cls, o, b: ("green", [])
    m.root_only_file = lambda cls, held: "F"
    for held, want in (([], False), (["new: x"], True)):
        m.hold_back = lambda cls, red, h=held: (red, h)
        buf = io.StringIO()
        with contextlib.redirect_stdout(buf):
            m.compare()
        eq("held back" in buf.getvalue(), want, repr(held))


def plant_polkit(files):
    """The first polkit rule dir lists `files` ({name: text}), the second is empty."""
    def read(p, k="file"):
        if k == "list":
            return m.Got(m.READ, sorted(files) if p == m.POLKIT_RULE_DIRS[0] else [], None, "")
        return m.Got(m.READ, files[p.rsplit("/", 1)[1]].encode(), None, "")
    m.host_read = read
    return NS(users={"root": (0, 0), "bob": (5, 5)}, canon=lambda n: n, canonical=lambda uid: "root", members=lambda n: ["carol"] if n == "wheel" else [])


GRANT_BOB = 'if (subject.user == "bob") { return polkit.Result.YES; }\nreturn polkit.Result.NO;'
BOB_TO_ROOT = [("u:root", "polkit rule /etc/polkit-1/rules.d/b.rules grants it root (user bob)")]


def reach_polkit_reads_only_files_named_rules():
    v = plant_polkit({"a.txt": GRANT_BOB, "b.rules": GRANT_BOB})
    e = m.Edges()
    m.reach_polkit(e, v)
    eq(dict(e.table), {"u:bob": BOB_TO_ROOT})


def reach_polkit_an_admin_rule_names_its_users_and_groups_and_only_an_admin_rule_does():
    v = plant_polkit({"b.rules": 'polkit.addAdminRule(function(a, s) { return ["unix-user:bob", "unix-group:wheel"]; });',
                      "c.rules": 'var x = "unix-user:bob";'})
    e = m.Edges()
    m.reach_polkit(e, v)
    eq(dict(e.table), {"u:bob": BOB_TO_ROOT,
                       "u:carol": [("u:root", "polkit rule /etc/polkit-1/rules.d/b.rules grants it root (group wheel)")]})


def reach_polkit_an_unknown_result_is_unread_a_denial_grants_nothing_an_unconditional_grant_is_everyone():
    raises(m.Unread, m.reach_polkit, m.Edges(), plant_polkit({"b.rules": "return polkit.Result.WEIRD;"}))
    e = m.Edges()
    m.reach_polkit(e, plant_polkit({"b.rules": "return polkit.Result.NO;"}))
    eq(dict(e.table), {})
    m.reach_polkit(e, plant_polkit({"b.rules": "return polkit.Result.YES;"}))
    eq(dict(e.table), {"u:bob": [("u:root", "polkit rule /etc/polkit-1/rules.d/b.rules grants it root (everyone)")]})


def polkit_who_a_conjunction_of_group_terms_admits_what_its_first_group_term_admits():
    eq(m.polkit_who('subject.isInGroup("a") && subject.isInGroup("b")'), frozenset([("g", "a")]))


def plant_cron(text):
    m.CRON_SPOOLS, m.CRON_FILES, m.CRON_DIRS = (), ("/etc/crontab",), ()
    m.host_read = lambda p, k="file": m.Got(m.READ, text.encode(), None, "")


def timer_findings_counts_only_the_job_lines_that_name_the_user():
    plant_cron("#0 0 0 0 0 aether x\nMAILTO=x a b c d aether\n\n@reboot aether job\n0 0 * * * aether job\n0 0 * * * other job\n")
    plant_run(R(0, "", ""))
    eq(m.timer_findings("aether"), ["timers: crontab line of aether in /etc/crontab"] * 2)


def timer_findings_keeps_the_cron_findings_when_there_is_no_atq_and_no_at_spool():
    plant_cron("0 0 * * * aether job\n")
    m.run = lambda argv, stdin=None: (_ for _ in ()).throw(m.Unread("no atq"))
    m.tool = lambda name: "/usr/bin/" + name
    m.is_dir = lambda p: False
    eq(m.timer_findings("aether"), ["timers: crontab line of aether in /etc/crontab"])
    m.is_dir = lambda p: True
    raises(m.Unread, m.timer_findings, "aether")


def read_aether_a_view_that_cannot_be_built_is_unread_and_no_step_runs():
    m.read_admins = lambda o: frozenset()
    m.find_account = lambda: ACCOUNT
    m.View = lambda account, privileged=None: (_ for _ in ()).throw(m.Unread("boom"))
    o = m.read_aether({"take": False, "subject": NS(user="u", uid=7), "taken_as": "t"})
    eq((o.unread, o.rules), (["aether: boom"], []))


def reach_units_names_the_user_of_a_unit_whose_path_aether_may_write_or_owns():
    units = [{"Id": "c.service", "User": "2001", "P": "/x", "ActiveState": "inactive"},
             {"Id": "b.service", "P": "/y", "ActiveState": "inactive"}]
    m.units = lambda: units
    m.unit_files = lambda d: set(d.get("P", "").split())
    m.chain_hits = lambda *a, **k: ({"/x": ("/x/c", "owned"), "/y": ("/y/c", "writable")}, None)
    v = NS(uid=2002, gid=2002, aether={"aether"}, principal=lambda t: "P" + t, canon=lambda n: "C" + n)
    e = m.Edges()
    m.reach_units(e, v)
    eq(dict(e.table), {"u:aether": [
        ("u:P#2001", "unit c.service: /x/c is owned by aether, so aether runs as P#2001"),
        ("u:P#0", "unit b.service: path /y: component /y/c writable by aether, so aether runs as P#0")]})


def reach_units_a_unit_without_a_user_runs_as_uid_0_whatever_the_name_of_it():
    m.units = lambda: [{"Id": "b.service", "P": "/y", "ActiveState": "inactive"}]
    m.unit_files = lambda d: set(d.get("P", "").split())
    m.chain_hits = lambda *a, **k: ({"/y": ("/y/c", "writable")}, None)
    m.read_text = lambda p: "root:x:5:5::/r:/s\ntoor:x:0:0::/r:/s\n" if p == "/etc/passwd" else ""
    m.getent = lambda db, key: None
    v = m.View(ACCOUNT, {0: "root", 2001: "temper"})
    e = m.Edges()
    m.reach_units(e, v)
    eq([d for d, _ in e.table["u:aether"]], ["u:root"])


def read_aether_a_signed_id_in_the_passwd_line_of_aether_is_read_and_a_malformed_one_is_unread():
    m.read_admins = lambda o: frozenset()
    m.find_account = lambda: ["aether", "x", "+2002", "2002", "", "/h", "/s"]
    m.View = lambda account, privileged=None: (_ for _ in ()).throw(m.Unread("reached the view"))
    o = m.read_aether({"take": False, "subject": NS(user="u", uid=7), "taken_as": "t"})
    eq(o.unread, ["aether: reached the view"])
    m.find_account = lambda: ["aether", "x", "2002", "g", "", "/h", "/s"]
    o = m.read_aether({"take": False, "subject": NS(user="u", uid=7), "taken_as": "t"})
    eq(o.unread, ["aether: passwd line of aether is malformed"])


def reach_polkit_a_grant_gives_the_canonical_name_of_uid_0():
    v = plant_polkit({"a.rules": GRANT_BOB})
    v.canonical = lambda uid: "R%d" % uid
    e = m.Edges()
    m.reach_polkit(e, v)
    assert "u:R0" in {d for _, ds in e.table.items() for d, _ in ds}, dict(e.table)


def reach_sudo_a_negated_user_or_group_is_no_edge():
    m.sudo_rules = lambda name: [("!x:!g", "(!x:!g) ALL"), ("y:g", "(y:g) ALL")]
    v = NS(users={"bob": (5, 5)}, canon=lambda n: n, principal=lambda t: t, gid_name=lambda g: g,
           uid_of=lambda n: 5, gid_of=lambda t: None)
    e = m.Edges()
    m.reach_sudo(m.Obs(), e, v, NS(), {}, frozenset())
    eq([d for d, _ in e.table["u:bob"]], ["u:y", "g:g"])


def view_group_a_record_without_a_member_field_has_no_members():
    plant_view("grp:x:5")
    eq(m.View(ACCOUNT).group("grp"), (5, []))


def resolve_a_relative_link_target_continues_from_the_directory_of_the_link():
    def read(p, k="file"):
        if p == "/a/l" and k == "lstat":
            return m.Got(m.READ, None, NS(st_mode=0o120777), "")
        if p == "/a/l" and k == "link":
            return m.Got(m.READ, "b", None, "")
        if p == "/z" and k == "lstat":
            return m.Got(m.READ, None, NS(st_mode=0o120777), "")
        if p == "/z" and k == "link":
            return m.Got(m.READ, "/q", None, "")
        return m.Got(m.ABSENT, None, None, "gone")
    m.host_read = read
    eq(m.resolve("/a/l/c"), "/a/b/c")
    eq(m.resolve("/a/z/c"), "/a/z/c")
    eq(m.resolve("/z/c"), "/q/c")


def timer_findings_a_short_cron_line_names_nobody():
    plant_cron("0 0 * *\nonly three words\n0 0 * * * aether job\n")
    plant_run(R(0, "", ""))
    eq(m.timer_findings("aether"), ["timers: crontab line of aether in /etc/crontab"])


def view_group_getent_members_are_listed_without_empty_names():
    plant_view("grp:x:5:u1,u2,,u3")
    eq(m.View(ACCOUNT).group("grp"), (5, ["u1", "u2", "u3"]))


def view_group_file_lines_with_and_without_a_member_field():
    plant_view(None, "grp:x:5\nwh:x:6:a,,b\n")
    v = m.View(ACCOUNT)
    eq((v.groups["grp"], v.groups["wh"]), ((5, []), (6, ["a", "b"])))


def host_read_follows_a_link_for_a_file_and_refuses_it_for_nofollow():
    import tempfile
    d = tempfile.mkdtemp()
    with open(d + "/f", "w") as f:
        f.write("x")
    os.symlink("f", d + "/l")
    m.ROOT = d
    eq(m.host_read("/l").data, b"x")
    eq(m.host_read("/l", "nofollow").state, m.UNREADABLE)
    eq(m.host_read("/f", "nofollow").data, b"x")


def root_only_file_wants_a_directory_of_uid_zero_under_the_real_root():
    import stat, tempfile
    m.ROOT, m.RUN_DIR = "", tempfile.mkdtemp()
    other = os.geteuid() or 1
    m.host_read = lambda p, k="file": m.Got(m.READ, None, NS(st_mode=stat.S_IFDIR | 0o755, st_uid=other), "")
    raises(m.Refused, m.root_only_file, "D1", ["x"])


def closure_red_runs_nothing_as_aether():
    m.chain_hits = lambda *a, **k: (_ for _ in ()).throw(AssertionError("chain_hits (a program as aether) called"))
    m.closure_red(m.Edges(), {"root"}, set())


def closure_red_names_every_edge_that_reaches_and_nothing_that_may_run_as_aether():
    e = m.Edges()
    e.add("u:aether", "u:root", "p1")
    e.add("u:bob", "u:aether", "p2")
    e.add("u:bob", "u:zzz", "p3")
    eq(m.closure_red(e, {"root"}, set()), [
        "aether: p1 (path: aether -> root)",
        "aether: principal bob: p2 (path: bob -> aether -> root)"])


def units_skips_an_empty_block_of_the_show_answer():
    m.UNIT_CACHE.clear()
    plant_run(R(0, "a.service loaded\nb.service loaded\n", ""), R(0, "Id=a.service\n\n\n\nId=b.service\n", ""))
    eq(m.units(), [{"Id": "a.service"}, {"Id": "b.service"}])


def sudo_rules_a_runas_list_that_is_not_closed_is_unread():
    head = "User u may run the following commands on h:\n"
    plant_run(R(0, head + "    (root NOPASSWD: ALL\n", ""))
    raises(m.Unread, m.sudo_rules, "u")


def reach_sudo_a_group_given_by_gid_is_named_by_the_table_or_by_its_name_else_by_its_token():
    m.sudo_rules = lambda name: [(":#5", "(:#5) ALL"), (":#6", "(:#6) ALL"), (":plain", "(:plain) ALL")]
    v = NS(users={"bob": (5, 5)}, canon=lambda n: n, principal=lambda t: t, gid_name=lambda g: "n%d" % g,
           uid_of=lambda n: 5, gid_of=lambda t: int(t[1:]) if t.startswith("#") else None)
    e = m.Edges()
    m.reach_sudo(m.Obs(), e, v, NS(), {5: "docker"}, frozenset())
    eq([d for d, _ in e.table["u:bob"]], ["g:docker", "g:n6", "g:plain"])


def plant_admins(state, data=b"", uid=0, mode=0o100644, dirs=None):
    """The list as `state`; a directory of its path (lstat) is root's and 755 unless `dirs` names it: {path: (uid, mode)}."""
    m.ROOT = ""
    dirs = dirs or {}

    def read(p, k="file"):
        if k == "lstat":
            d_uid, d_mode = dirs.get(p, (0, 0o040755))
            return m.Got(m.READ, None, NS(st_uid=d_uid, st_mode=d_mode), "boom")
        return m.Got(state, data, NS(st_uid=uid, st_mode=mode), "boom")

    m.host_read = read


def admins_a_list_of_another_owner_is_red_and_not_believed():
    plant_admins(m.READ, b"aether\n", uid=1000)
    o = m.Obs()
    eq(m.read_admins(o), frozenset())
    eq(o.rules, ["aether: /etc/temper/admins is not root-only (owner uid 1000, mode 644)"])


def admins_a_directory_on_the_path_that_group_or_other_writes_is_red_and_the_list_not_believed():
    for d in ("/etc/temper", "/etc"):
        for mode in (0o040775, 0o040757, 0o040770, 0o040707):
            plant_admins(m.READ, b"aether\n", dirs={d: (0, mode)})
            o = m.Obs()
            eq(m.read_admins(o), frozenset(), "%s %o" % (d, mode))
            eq(o.rules, ["aether: /etc/temper/admins is not root-only (directory %s: owner uid 0, mode %o)" % (d, mode & 0o7777)])


def admins_a_directory_on_the_path_of_another_owner_is_red_and_the_list_not_believed():
    for d in ("/etc/temper", "/etc"):
        plant_admins(m.READ, b"aether\n", dirs={d: (1000, 0o040755)})
        o = m.Obs()
        eq(m.read_admins(o), frozenset(), d)
        eq(o.rules, ["aether: /etc/temper/admins is not root-only (directory %s: owner uid 1000, mode 755)" % d])


def admins_a_directory_on_the_path_that_is_a_link_is_red_and_the_list_not_believed():
    plant_admins(m.READ, b"aether\n", dirs={"/etc/temper": (0, 0o120755)})
    o = m.Obs()
    eq(m.read_admins(o), frozenset())
    eq(o.rules, ["aether: /etc/temper/admins is not root-only (directory /etc/temper: owner uid 0, mode 755)"])


def admins_a_directory_that_cannot_be_read_is_unread():
    plant_admins(m.READ, b"aether\n")
    real = m.host_read
    m.host_read = lambda p, k="file": m.Got(m.UNREADABLE, None, None, "boom") if k == "lstat" else real(p, k)
    raises(m.Unread, m.read_admins, m.Obs())


def admins_a_list_of_root_that_only_root_writes_is_believed():
    plant_admins(m.READ, b"aether\nsiy\n")
    o = m.Obs()
    eq(m.read_admins(o), frozenset({"aether", "siy"}))
    eq(o.rules, [])


def admins_absent_is_empty_unreadable_is_unread():
    plant_admins(m.ABSENT)
    o = m.Obs()
    eq(m.read_admins(o), frozenset())
    eq(o.rules, [])
    plant_admins(m.UNREADABLE)
    raises(m.Unread, m.read_admins, m.Obs())


def reach_groups_asks_nothing_of_aether_when_the_list_names_it():
    m.run = lambda argv, stdin=None: (_ for _ in ()).throw(AssertionError("id -G asked for an admin"))
    m.pids_of = lambda s: (_ for _ in ()).throw(AssertionError("the processes of an admin read"))
    v = NS(users={"bob": (5, 7)}, uid=2002, gid=2002, canon=lambda n: n, holders=lambda g: ["bob"] if g == 7 else [])
    e = m.Edges()
    m.reach_groups(e, v, NS(), {7: "docker"}, frozenset({"aether"}))
    eq([d for d, _ in e.table["u:bob"]], ["g:docker"])


def reach_sudo_asks_nothing_of_an_admin():
    asked = []
    m.sudo_rules = lambda name: asked.append(name) or []
    v = NS(users={"aether": (2, 2), "bob": (5, 5), "siy": (6, 6)}, canon=lambda n: n, uid_of=lambda n: {"aether": 2, "bob": 5, "siy": 6}[n])
    m.reach_sudo(m.Obs(), m.Edges(), v, NS(), {}, frozenset({"aether", "siy"}))
    eq(asked, ["bob"])


def read_aether_reads_the_list_and_builds_the_view_even_where_no_account_of_aether_exists():
    def listed(o):
        o.rules.append("aether: the list is not root-only")
        return frozenset()
    seen = []
    m.read_admins = listed
    m.find_account = lambda: None
    m.View = lambda account, privileged=None: seen.append(account) or (_ for _ in ()).throw(m.Unread("boom"))
    o = m.read_aether({"take": False, "subject": NS(user="u", uid=7), "taken_as": "t"})
    eq((o.unread, o.rules, seen), (["aether: boom"], ["aether: the list is not root-only"], [None]))


def view_without_an_account_of_aether_knows_no_aether_and_no_uid():
    m.read_text = lambda p: "root:x:0:0::/root:/bin/sh\nbob:x:5:6::/h:/bin/sh\n" if p == "/etc/passwd" else ""
    m.getent = lambda db, key: (_ for _ in ()).throw(AssertionError("getent asked for the uid of an absent aether"))
    v = m.View(None)
    eq((v.uid, v.gid, v.aether, v.canon("aether"), sorted(v.users)), (None, None, set(), "aether", ["bob", "root"]))


def read_aether_an_unreadable_list_is_unread_and_the_take_reads_no_list():
    m.read_admins = lambda o: (_ for _ in ()).throw(m.Unread("cannot read /etc/temper/admins: no"))
    m.find_account = lambda: None
    o = m.read_aether({"take": False, "subject": NS(user="u", uid=7), "taken_as": "t"})
    eq((o.unread, o.rules), (["aether: cannot read /etc/temper/admins: no"], []))
    o = m.read_aether({"take": True})
    eq((o.unread, o.rules), ([], []))


CHECKS = {k: v for k, v in sorted(globals().items()) if isinstance(v, types.FunctionType) and v.__module__ == "__main__" and k not in ("R", "plant_run", "raises", "eq", "plant_empty_cron", "plant_pid_ns", "plant_view", "plant_polkit", "plant_cron", "plant_admins", "plant_ledger", "six_field_line")}

if sys.argv[2] == "--list":
    print("\n".join(CHECKS))
    sys.exit(0)
try:
    CHECKS[sys.argv[2]]()
except AssertionError as e:
    print("FAIL %s: %s" % (sys.argv[2], e))
    sys.exit(1)
print("OK")
