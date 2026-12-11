# Unit checks of drift-read's own functions (loaded as a module, the host planted by hand). argv: <drift-read> <check>. Prints OK, or exits 1 with why.
import importlib.machinery, importlib.util, sys, types, json, io, os, contextlib, signal

NS = types.SimpleNamespace
sys.dont_write_bytecode = True  # loading drift-read must not drop a __pycache__ into ops/v2
loader = importlib.machinery.SourceFileLoader("drift_read", sys.argv[1])
m = importlib.util.module_from_spec(importlib.util.spec_from_loader("drift_read", loader))
loader.exec_module(m)

_real_host_read = m.host_read


def _guarded_host_read(path, *a, **k):
    # a check plants every host read it makes; the test host's own exceptions list (root:root 0600 on bigboy, absent in CI) must never be opened
    assert path != "/etc/temper/exceptions", "the check opened the real %s: plant it (plant_exceptions) or stub m.read_exceptions" % path
    return _real_host_read(path, *a, **k)


m.host_read = _guarded_host_read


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
    m.installed_rows_digest = lambda rows_digest: "a" * 32
    ok = six_field_line()
    for text in ("", "\n  \n", "a b c\n", ok.rstrip("\n"), ok[:-1] + "d\n", "older " + ok, ok.replace(" pin ", " pin x "),
                 "2026-12-01T00:00:00Z first-act %s %s %s pin deadbeef\n" % ("a" * 32, "b" * 32, "b" * 32), six_field_line() + "\n",
                 "no good line\n" + ok, ok + "no good line\n" + ok):  # C-V245-R1 F4: a bad line anywhere, not only the last, is unread
        plant_ledger(text)
        raises(m.Unread, m.ledger_rules, m.Obs(), "pin", False)


def ledger_rules_the_last_line_governs_and_the_six_field_line_is_the_form():
    m.md5_nofollow = lambda p: {m.INPUTS[0]: "a" * 32, m.INPUTS[1]: "b" * 32}[p]
    m.installed_rows_digest = lambda rows_digest: "a" * 32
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
    m.installed_rows_digest = lambda rows_digest: want[m.INPUTS[0]]  # field 3 as installed (C-SWITCH-R10c1; its own checks: ledger_rules_field_3_...)
    m.ledger_rules(m.Obs(), "pin", True)  # every input matches: no refusal
    for bad in m.INPUTS:
        m.md5_nofollow = lambda p, b=bad: "other" if p == b else want[p]
        m.installed_rows_digest = lambda rows_digest, b=bad: "other" if b == m.INPUTS[0] else want[m.INPUTS[0]]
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


def polkit_group_call_with_a_space_before_its_parenthesis_reads_the_group():
    # Ubuntu desktop rules (gnome-control-center, NetworkManager, gtk.vfs) write `subject.isInGroup ("sudo")`: JavaScript allows the space
    eq(m.polkit_who('subject.isInGroup ("sudo")'), frozenset([("g", "sudo")]))
    eq(m.polkit_who('subject.isInGroup ( "g" ) && subject.local'), frozenset([("g", "g")]))
    eq(m.polkit_who('(subject.isInGroup ("sudo") || subject.isInGroup ("netdev"))'), frozenset([("g", "sudo"), ("g", "netdev")]))
    raises(m.Unread, m.polkit_who, 'subject.isInGroupX ("sudo")')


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
    code = 'if (subject.user == "a") { if (action.id == "}") return polkit.Result.NO; return polkit.Result.YES; }'
    eq(m.polkit_returns("r", code), [("NO", ['subject.user == "a"', 'action.id == "}"']), ("YES", ['subject.user == "a"'])])


def polkit_returns_a_closing_brace_ends_the_single_statements_open_inside_its_block():
    one = 'if (subject.user == "a") { if (subject.local) return polkit.Result.NO }\nreturn polkit.Result.YES;'
    eq(m.polkit_returns("r", one), [("NO", ['subject.user == "a"', "subject.local"]), ("YES", [])])
    two = 'if (subject.user == "a") { if (subject.local) ; else return polkit.Result.NO }\nreturn polkit.Result.YES;'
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


def rule(body):
    return "polkit.addRule(function(action, subject) {\n%s\n});\n" % body


def plant_polkit(files):
    """The first polkit rule dir lists `files` ({name: text}; a text that adds no rule is a rule's body, wrapped in one), the second is empty."""
    files = {n: t if "polkit.add" in t else rule(t) for n, t in files.items()}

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
                      "c.rules": 'if (action.id == "unix-user:bob") return polkit.Result.NO;'})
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


BIGBOY = os.path.join(os.path.dirname(os.path.abspath(__file__)), "polkit-bigboy")  # real rule files copied byte for byte from bigboy (C-SWITCH-R10 1)


def polkit_file_principals(name, text):
    """The principal set reach_polkit draws for ONE rule file: ("u", user), ("g", group) or ("*", "") for everyone; a group's members are
    shown as `@group`, so each edge names the term that admitted it."""
    v = plant_polkit({name: text})
    v.users, v.canonical, v.members = {"root": (0, 0), "*everyone*": (1, 1)}, (lambda uid: "ROOT"), (lambda n: ["@" + n])
    e = m.Edges()
    m.reach_polkit(e, v)
    out = set()
    for src in e.table:
        who = src[2:]
        out.add(("*", "") if who == "*everyone*" else (("g", who[1:]) if who.startswith("@") else ("u", who)))
    return out


BIGBOY_PRINCIPALS = {
    "20-gnome-initial-setup.rules": m.Unread,  # `return 'yes'` under `if (actionMatches)`: a string result is a result, and `actionMatches` is a condition it cannot read
    "20-gnome-remote-desktop.rules": {("u", "gnome-remote-desktop")},
    "49-ubuntu-admin.rules": {("g", "admin"), ("g", "sudo")},
    "50-default.rules": {("g", "sudo")},
    "com.ubuntu.desktop.rules": {("g", "lpadmin"), ("g", "sudo")},
    "gamemode.rules": {("g", "gamemode")},
    "gnome-control-center.rules": {("g", "sudo")},
    "org.a11y.brlapi.rules": {("g", "brlapi")},
    "org.freedesktop.GeoClue2.rules": {("u", "geoclue")},
    "org.freedesktop.NetworkManager.rules": {("g", "sudo"), ("g", "netdev")},
    "org.freedesktop.bolt.rules": {("g", "sudo")},
    "org.freedesktop.fwupd.rules": {("g", "sudo")},
    "org.freedesktop.packagekit.rules": {("g", "sudo")},
    "org.gtk.vfs.file-operations.rules": {("g", "sudo")},
    "sssd-pcsc.rules": {("u", "root")},
    "systemd-networkd.rules": {("u", "systemd-network")},
}


def polkit_every_real_bigboy_rule_file_reads_its_exact_principal_set():
    names = sorted(n for n in os.listdir(BIGBOY) if n.endswith(".rules"))
    eq(names, sorted(BIGBOY_PRINCIPALS), "the fixture files")
    for name in names:
        with open(os.path.join(BIGBOY, name), "rb") as f:
            text = f.read().decode("utf-8")
        want = BIGBOY_PRINCIPALS[name]
        if want is m.Unread:
            raises(m.Unread, polkit_file_principals, name, text)
        else:
            eq(polkit_file_principals(name, text), want, name)


# Each form the reader matches, as its tokens: JavaScript allows any whitespace (newlines too) between two tokens, never inside one.
POLKIT_TERMS = [
    (["subject", ".", "user", "==", '"bob"'], frozenset([("u", "bob")])),
    (['"bob"', "===", "subject", ".", "user"], frozenset([("u", "bob")])),
    (["subject", ".", "user", "===", "'bob'"], frozenset([("u", "bob")])),
    (["subject", ".", "isInGroup", "(", '"sudo"', ")"], frozenset([("g", "sudo")])),
    (["subject", ".", "isInGroup", "(", "'sudo'", ")"], frozenset([("g", "sudo")])),
    (["action", ".", "id", "==", '"org.x"'], None),
    (["action", ".", "id", ".", "indexOf", "(", '"org.x."', ")", "===", "0"], None),
    (["subject", ".", "local"], None),
    (["subject", ".", "active", "==", "true"], None),
    (["subject", ".", "system_unit", "==", '"u.service"'], None),
]
GAPS = (" ", "\n", "\t\n  ", "\r\n")


def polkit_whitespace_and_newlines_at_every_token_boundary_of_a_condition_are_read():
    for tokens, want in POLKIT_TERMS:
        for gap in GAPS:
            for at in range(1, len(tokens)):  # one boundary at a time, then all of them
                eq(m.polkit_who("".join(tokens[:at]) + gap + "".join(tokens[at:])), want, repr(tokens) + " gap at %d" % at)
            eq(m.polkit_who(gap.join(tokens)), want, repr(gap.join(tokens)))
            eq(m.polkit_who("(" + gap + gap.join(tokens) + gap + ")"), want, "wrapped " + repr(gap))


def polkit_whitespace_and_newlines_at_every_token_boundary_of_a_result_are_read():
    tokens = ["return", "polkit", ".", "Result", ".", "YES", ";"]
    for gap in GAPS:
        for at in range(2, len(tokens)):  # `return` and what follows it need the gap already
            text = 'if (subject.user == "bob") { ' + " ".join(tokens[:1]) + " " + "".join(tokens[1:at]) + gap + "".join(tokens[at:]) + " }"
            eq(m.polkit_returns("r", text), [("YES", ['subject.user == "bob"'])], repr(text))
        text = "if" + gap + "(" + gap + 'subject.user == "bob"' + gap + ")" + gap + "{" + gap + gap.join(tokens) + gap + "}"
        eq(m.polkit_returns("r", text), [("YES", ['subject.user == "bob"'])], repr(text))


def polkit_a_result_spaced_or_bracketed_out_of_a_return_is_unread():
    for text in ("var x = polkit . Result . YES; return x;", "var x = polkit\n.Result.YES; return x;", 'return polkit["Result"].YES;',
                 'var R = polkit.Result; return R.YES;', 'return polkit.Result["YES"];'):
        raises(m.Unread, m.polkit_returns, "r", text)


def polkit_a_string_result_is_a_result():
    # polkit takes the result's string value as the result: `return "yes"` grants as polkit.Result.YES does
    eq(m.polkit_returns("r", 'if (subject.user == "bob") { return "yes"; }'), [("YES", ['subject.user == "bob"'])])
    eq(m.polkit_returns("r", "if (subject.user == 'bob') return 'auth_self_keep';"), [("AUTH_SELF_KEEP", ["subject.user == 'bob'"])])
    eq(m.polkit_returns("r", 'return "no";'), [("NO", [])])
    for text in ('var x = "yes"; return x;', 'return ok ? "yes" : "no";', 'return "y\\x65s";', 'var x = "y\\x65s"; return x;', "return 'a\\'' || \"yes\";"):
        raises(m.Unread, m.polkit_returns, "r", text)


def polkit_a_malformed_condition_stays_unread_whatever_its_spacing():
    for cond in ('subject.isInGroup ("sudo"', 'subject . isInGroupX ("sudo")', 'subject.user = "bob"', 'subject . . user == "bob"',
                 'subject.user == bob', 'subject.user == "bo\\x62"', 'subject.isInGroup ("su\\x64o")', 'subject.isInGroup ("a", "b")',
                 'subject.user = = "bob"', 'action.id.indexOf ("org.x") == 1', 'subject.user == "bob" "x"', "subject.user == 'bob\""):
        raises(m.Unread, m.polkit_who, cond)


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
    m.read_exceptions = lambda o: frozenset()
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
    m.read_exceptions = lambda o: frozenset()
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
    m.read_exceptions = lambda o: frozenset()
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


# ---- C-SWITCH-R10 (2), amendments a and b: exception rows (account, kind, object, fingerprint, attestation) --------------------------------------
SHA_A, SHA_B = "a" * 64, "b" * 64


def exception_rows_are_one_shape_for_polkit_group_and_attested_and_any_other_line_is_unread():
    text = ("# the operator's list\n\ncups-browsed polkit /usr/share/polkit-1/rules.d/c.rules %s\n  geoclue   polkit /etc/polkit-1/rules.d/g.rules %s  # why\n"
            "syslog group adm 4\ngis polkit /usr/share/polkit-1/rules.d/i.rules %s siy cto 2026-12-10\n") % (SHA_A, SHA_B, SHA_A)
    eq(m.exception_rows(text, "f"), frozenset([("cups-browsed", "polkit", "/usr/share/polkit-1/rules.d/c.rules", SHA_A, None),
                                               ("geoclue", "polkit", "/etc/polkit-1/rules.d/g.rules", SHA_B, None),
                                               ("syslog", "group", "adm", "4", None),
                                               ("gis", "polkit", "/usr/share/polkit-1/rules.d/i.rules", SHA_A, ("siy", "cto", "2026-12-10"))]))
    for bad in ("geoclue polkit /etc/x.rules", "geoclue polkit /etc/x.rules %s extra" % SHA_A, "geoclue polkit etc/x.rules %s" % SHA_A,
                "geoclue polkit /etc/x.rules %s" % SHA_A.upper(), "geoclue polkit /etc/x.rules %s" % SHA_A[:63], "Geo:clue polkit /etc/x.rules %s" % SHA_A,
                "root polkit /etc/x.rules %s" % SHA_A, "geoclue /etc/x.rules %s" % SHA_A, "geoclue sudo /etc/x.rules %s" % SHA_A,
                "syslog group adm", "syslog group adm x", "syslog group adm 04", "syslog group adm -4", "syslog group /adm 4", "root group adm 4",
                "syslog group adm 4 siy cto 2026-12-10", "gis polkit /i.rules %s siy siy 2026-12-10" % SHA_A, "gis polkit /i.rules %s siy cto" % SHA_A,
                "gis polkit /i.rules %s siy cto 10-12-2026" % SHA_A):
        raises(m.Unread, m.exception_rows, bad + "\n", "f")


def plant_exceptions(state, data=b"", uid=0, mode=0o100600, dirs=None):
    plant_admins(state, data, uid, mode, dirs)
    m.EXCEPTIONS_GIVEN = None


GEO_ROW_LINE = "geoclue polkit /etc/polkit-1/rules.d/g.rules %s\n" % SHA_A
GEO_ROW_TUPLE = ("geoclue", "polkit", "/etc/polkit-1/rules.d/g.rules", SHA_A, None)


def exceptions_a_root_only_file_is_believed_absent_is_none_unreadable_is_unread():
    plant_exceptions(m.READ, GEO_ROW_LINE.encode())
    o = m.Obs()
    eq(m.read_exceptions(o), frozenset([GEO_ROW_TUPLE]))
    eq(o.rules, [])
    plant_exceptions(m.ABSENT)
    eq(m.read_exceptions(m.Obs()), frozenset())
    plant_exceptions(m.UNREADABLE)
    raises(m.Unread, m.read_exceptions, m.Obs())


def exceptions_a_file_another_uid_owns_or_others_write_is_red_and_not_believed():
    for uid, mode, dirs, why in ((1000, 0o100600, None, "owner uid 1000, mode 600"), (0, 0o100620, None, "owner uid 0, mode 620"),
                                 (0, 0o100602, None, "owner uid 0, mode 602"),
                                 (0, 0o100600, {"/etc/temper": (0, 0o040775)}, "directory /etc/temper: owner uid 0, mode 775"),
                                 (0, 0o100600, {"/etc": (1000, 0o040755)}, "directory /etc: owner uid 1000, mode 755")):
        plant_exceptions(m.READ, GEO_ROW_LINE.encode(), uid, mode, dirs)
        o = m.Obs()
        eq(m.read_exceptions(o), frozenset(), why)
        eq(o.rules, ["aether: /etc/temper/exceptions is not root-only (%s)" % why])


def exceptions_given_by_the_provisioner_are_judged_as_given_and_nothing_is_read():
    m.host_read = lambda p, k="file": (_ for _ in ()).throw(AssertionError("read %s" % p))
    m.EXCEPTIONS_GIVEN = GEO_ROW_LINE
    eq(m.read_exceptions(m.Obs()), frozenset([GEO_ROW_TUPLE]))
    m.EXCEPTIONS_GIVEN = "geoclue polkit g.rules x\n"
    raises(m.Unread, m.read_exceptions, m.Obs())


GRANT_GEO = rule('if (subject.user == "geo") { return polkit.Result.YES; }')
GEO_SHA = __import__("hashlib").sha256(GRANT_GEO.encode()).hexdigest()
GEO_PATH = "/etc/polkit-1/rules.d/g.rules"
GEO_ROW = ("geo", "polkit", GEO_PATH, GEO_SHA, None)
UNPARSED = rule('var granted = true; if (granted) return "yes";')
UNPARSED_SHA = __import__("hashlib").sha256(UNPARSED.encode()).hexdigest()
UNPARSED_PATH = "/etc/polkit-1/rules.d/u.rules"
ATTESTED_ROW = ("geo", "polkit", UNPARSED_PATH, UNPARSED_SHA, ("siy", "cto", "2026-12-10"))


def plant_geo(extra=None):
    v = plant_polkit(dict({"g.rules": GRANT_GEO}, **(extra or {})))
    v.users = {"root": (0, 0), "geo": (5, 5)}
    v.privileged = {0: "root", 7: "temper"}
    v.uid_of = lambda n: v.users[n][0] if n in v.users else None
    return v


def reach_polkit_a_row_whose_hash_matches_exempts_that_accounts_grants_in_that_file_only():
    v = plant_geo({"h.rules": GRANT_GEO})
    e = m.Edges()
    eq(m.reach_polkit(e, v, frozenset([GEO_ROW])), (frozenset([GEO_ROW]), frozenset()))
    eq(e.reported("u:geo"), [("u:root", "polkit rule /etc/polkit-1/rules.d/h.rules grants it root (user geo)")])
    eq(e.excepted, {("u:geo", "u:root", "polkit rule /etc/polkit-1/rules.d/g.rules grants it root (user geo)")}, "the exempted grant stays in the closure (v303 B1)")


def reach_polkit_a_row_whose_hash_does_not_match_exempts_nothing():
    v = plant_geo()
    e = m.Edges()
    eq(m.reach_polkit(e, v, frozenset([("geo", "polkit", GEO_PATH, SHA_A, None)])), (frozenset(), frozenset()))
    eq(dict(e.table), {"u:geo": [("u:root", "polkit rule /etc/polkit-1/rules.d/g.rules grants it root (user geo)")]})


def reach_polkit_a_group_row_exempts_no_polkit_grant():
    v = plant_geo()
    e = m.Edges()
    eq(m.reach_polkit(e, v, frozenset([("geo", "group", GEO_PATH, "5", None)])), (frozenset(), frozenset()))
    eq(dict(e.table), {"u:geo": [("u:root", "polkit rule /etc/polkit-1/rules.d/g.rules grants it root (user geo)")]})


def reach_polkit_an_unparsed_file_is_unread_unless_an_attested_row_matches_its_sha256():
    v = plant_geo({"u.rules": UNPARSED})
    raises(m.Unread, m.reach_polkit, m.Edges(), v, frozenset())
    raises(m.Unread, m.reach_polkit, m.Edges(), v, frozenset([ATTESTED_ROW[:4] + (None,)]))  # an unattested row honours the bytes, not an unread file
    raises(m.Unread, m.reach_polkit, m.Edges(), v, frozenset([ATTESTED_ROW[:3] + (SHA_A, ATTESTED_ROW[4])]))  # attested, another sha256
    e = m.Edges()
    eq(m.reach_polkit(e, v, frozenset([ATTESTED_ROW])), (frozenset([ATTESTED_ROW]), frozenset([ATTESTED_ROW])))
    eq(e.reported("u:geo"), [("u:root", "polkit rule /etc/polkit-1/rules.d/g.rules grants it root (user geo)")])
    eq(e.excepted, {("u:geo", "u:root", "polkit rule %s grants it root (operator-attested: siy cto 2026-12-10)" % UNPARSED_PATH)}, "the attested grant is in the closure")


def plant_shell(shells):
    m.read_text = lambda p: "".join("%s:x:%d:%d::/h:%s\n" % (n, i + 5, i + 5, s) for i, (n, s) in enumerate(sorted(shells.items()))) if p == "/etc/passwd" else ""


def exception_red_a_row_not_honoured_is_red_naming_it():
    plant_shell({"geo": "/usr/sbin/nologin"})
    o = m.Obs()
    gone = ("geo", "polkit", GEO_PATH, SHA_A, None)
    group = ("geo", "group", "adm", "4", None)
    m.exception_red(o, m.Edges(), plant_geo(), frozenset([gone, group]), frozenset())
    eq(o.rules, ["aether: exception geo group adm 4: the group's gid is not the row's, or the group is gone",
                 "aether: exception geo polkit %s %s: the file's sha256 is not the row's, or the file is gone" % (GEO_PATH, SHA_A)])


def exception_red_only_the_three_no_login_shells_are_no_login():
    for row in (GEO_ROW, ("geo", "group", "adm", "4", None)):
        for shell in ("/usr/sbin/nologin", "/bin/false", "/usr/bin/false"):
            plant_shell({"geo": shell})
            o = m.Obs()
            m.exception_red(o, m.Edges(), plant_geo(), frozenset([row]), frozenset([row]))
            eq(o.rules, [], shell)
        for shell in ("/bin/bash", "", "/sbin/nologin", "/usr/sbin/nologin ", "/bin/falsey"):
            plant_shell({"geo": shell})
            o = m.Obs()
            m.exception_red(o, m.Edges(), plant_geo(), frozenset([row]), frozenset([row]))
            eq(o.rules, ["aether: exception account geo has a login shell (%s)" % shell], repr(shell))
        plant_shell({"other": "/usr/sbin/nologin"})
        o = m.Obs()
        m.exception_red(o, m.Edges(), plant_geo(), frozenset([row]), frozenset([row]))
        eq(o.rules, ["aether: exception account geo is not in /etc/passwd: its shell cannot be checked"])


def exception_red_any_edge_of_the_account_or_a_privileged_uid_is_another_privilege():
    plant_shell({"geo": "/usr/sbin/nologin"})
    for row in (GEO_ROW, ("geo", "group", "adm", "4", None)):
        e = m.Edges()
        e.add("u:geo", "u:nobody", "sudo runas (nobody) reaches temper or root: (nobody) ALL")
        o = m.Obs()
        m.exception_red(o, e, plant_geo(), frozenset([row]), frozenset([row]))
        eq(o.rules, ["aether: exception account geo holds another privilege: sudo runas (nobody) reaches temper or root: (nobody) ALL"])
        for uid, who in ((0, "root"), (7, "temper")):
            v = plant_geo()
            v.users["geo"] = (uid, 5)
            o = m.Obs()
            m.exception_red(o, m.Edges(), v, frozenset([row]), frozenset([row]))
            eq(o.rules, ["aether: exception account geo holds another privilege: uid %d, the uid of %s" % (uid, who)])


def exception_red_an_attested_row_is_printed_apart_and_only_an_honoured_one():
    plant_shell({"geo": "/usr/sbin/nologin"})
    o = m.Obs()
    m.exception_red(o, m.Edges(), plant_geo(), frozenset([ATTESTED_ROW, GEO_ROW]), frozenset([ATTESTED_ROW, GEO_ROW]))
    eq((o.rules, o.notes), ([], ["operator-attested: geo polkit %s %s siy cto 2026-12-10" % (UNPARSED_PATH, UNPARSED_SHA)]))
    o = m.Obs()
    m.exception_red(o, m.Edges(), plant_geo(), frozenset([ATTESTED_ROW]), frozenset())
    eq(o.notes, [])


def plant_groups(group):
    m.read_text = lambda p: ("root:x:0:0::/:/bin/sh\nsyslog:x:104:110::/h:/usr/sbin/nologin\nsiy:x:1000:1000::/h:/bin/bash\n" if p == "/etc/passwd"
                             else (group if p == "/etc/group" else ""))
    m.getent = lambda db, key: None
    return m.View(None, {0: "root"})


def reach_groups_a_group_row_whose_gid_matches_leaves_out_that_one_membership_only():
    row = ("syslog", "group", "adm", "4", None)
    v = plant_groups("adm:x:4:syslog,siy\nsyslog:x:110:\nsudo:x:27:syslog\n")
    e = m.Edges()
    eq(m.reach_groups(e, v, None, {4: "adm", 27: "sudo"}, {m.AETHER}, frozenset([row])), frozenset([row]))
    eq(sorted((k, d) for k in list(e.table) for d, _ in e.reported(k)), [("u:siy", "g:adm"), ("u:syslog", "g:sudo")])
    eq({(k, d) for k, d, _ in e.excepted}, {("u:syslog", "g:adm")}, "the exempted membership stays in the closure (v303 B1)")
    for gid in ("44", "0"):  # THE gid compare: a row whose gid is not the group's exempts nothing
        e = m.Edges()
        eq(m.reach_groups(e, v, None, {4: "adm", 27: "sudo"}, {m.AETHER}, frozenset([row[:3] + (gid, None)])), frozenset())
        eq(sorted((k, d) for k, ds in e.table.items() for d, _ in ds), [("u:siy", "g:adm"), ("u:syslog", "g:adm"), ("u:syslog", "g:sudo")])
    e = m.Edges()
    eq(m.reach_groups(e, v, None, {4: "adm"}, {m.AETHER}, frozenset([("syslog", "polkit", "adm", "4", None)])), frozenset())
    eq(sorted((k, d) for k, ds in e.table.items() for d, _ in ds), [("u:siy", "g:adm"), ("u:syslog", "g:adm")])


# ---- C-SWITCH-R10 amendment b: the reader concludes a grant set only from a WHOLE-file match --------------------------------------------------
GOOD = rule('if (subject.user == "bob") { return polkit.Result.YES; }')


def polkit_file_a_good_file_with_any_statement_appended_is_unread():
    eq(m.polkit_file("r", GOOD), ([("YES", ['subject.user == "bob"'])], set()))
    for extra in ("if (true) return polkit.Result.YES;", "if (true) { return polkit.Result.YES; }", 'return "yes";', "return 'yes';",
                  "return polkit.Result.YES;", "x = 1;", "f();"):
        for sep in ("\n", "", " ;\n"):
            raises(m.Unread, m.polkit_file, "r", GOOD + sep + extra)


def polkit_file_a_comment_hides_no_statement():
    for hidden in ("// note\u2028if (true) return polkit.Result.YES;", "// note\u2029return 'yes';", "// note\rreturn 'yes';",
                   "/* note */ return 'yes';", "<!-- note\nreturn 'yes';", "/* note\nreturn 'yes';", "--> note\n"):
        raises(m.Unread, m.polkit_file, "r", GOOD + hidden)
    eq(m.polkit_returns("r", "// note\u2028return polkit.Result.YES;"), [("YES", [])])  # inside a rule a line terminator ends the comment: the grant is read
    eq(m.polkit_returns("r", "/* x */ return /* y */ 'yes' // z\n;"), [("YES", [])])


def polkit_file_two_rules_one_unparseable_is_unread():
    for bad in ("var x = 1;", "if (actionMatches) { return polkit.Result.YES; }", 'if (subject.user == "a") while (x) { }', "return action;",
                "switch (x) { }", "return polkit.Result.YES ? 1 : 2;"):
        raises(m.Unread, m.polkit_file, "r", GOOD + rule(bad))
        raises(m.Unread, m.polkit_file, "r", rule(bad) + GOOD)
    found, admins = m.polkit_file("r", GOOD + 'polkit.addAdminRule(function(a, s) { return ["unix-group:wheel"]; });')
    eq((found, admins), ([("YES", ['subject.user == "bob"'])], {("g", "wheel")}))


def polkit_file_a_condition_under_a_denial_is_read_too():
    raises(m.Unread, m.polkit_file, "r", rule('if (granted) { return polkit.Result.NO; }'))
    raises(m.Unread, m.polkit_file, "r", rule('if (subject.user == "a") ; else if (granted) ; return polkit.Result.NO;'))


def polkit_file_an_admin_rule_returns_only_identities():
    for bad in ('return ["unix-netgroup:x"];', 'return [];', 'return ["unix-user:a",];', "return polkit.Result.YES;", 'return "unix-user:a";'):
        raises(m.Unread, m.polkit_file, "r", "polkit.addAdminRule(function(a, s) { %s });" % bad)


def polkit_file_gnome_initial_setup_is_unread():
    with open(os.path.join(BIGBOY, "20-gnome-initial-setup.rules"), "rb") as f:
        raises(m.Unread, m.polkit_file, "20-gnome-initial-setup.rules", f.read().decode("utf-8"))



# ---- v303 B1: an exception row exempts only the account itself from being reported; its edge stays, so whoever acts AS it is red ----------------
NOLOGIN = "/usr/sbin/nologin"


def reached_by(e, who):
    """The closure_red lines that name `who` as the reporting principal (aether's own lines name no principal)."""
    return [l for l in m.closure_red(e, {"root"}, frozenset()) if (l.startswith("aether: principal %s: " % who) if who != m.AETHER else not l.startswith("aether: principal "))]


def plant_geo_and_bob(extra=None):
    plant_shell({"geo": NOLOGIN, "bob": "/bin/bash"})
    v = plant_geo(extra)
    v.users["bob"] = (6, 6)
    v.principal = lambda t: t
    return v


def reach_polkit_an_exempted_account_is_not_reported_and_holds_no_other_privilege():
    v = plant_geo_and_bob()
    e = m.Edges()
    honoured, _ = m.reach_polkit(e, v, frozenset([GEO_ROW]))
    o = m.Obs()
    m.exception_red(o, e, v, frozenset([GEO_ROW]), honoured)
    eq(o.rules, [], "the honoured file's own grant is no other privilege")
    eq(m.closure_red(e, {"root"}, frozenset()), [], "the exempted account itself is not reported")


def closure_red_a_sudo_runas_to_an_account_a_polkit_row_exempts_is_red():
    v = plant_geo_and_bob()
    m.sudo_rules = lambda n: [("geo", "(geo) ALL")] if n == "bob" else []
    e = m.Edges()
    m.reach_sudo(m.Obs(), e, v, NS(), {}, frozenset())
    m.reach_polkit(e, v, frozenset([GEO_ROW]))
    got = reached_by(e, "bob")
    assert got and all("bob -> geo -> root" in l for l in got), "bob acts as geo, which a row exempts: %r" % got


def closure_red_a_unit_edge_into_an_account_a_polkit_row_exempts_is_red():
    v = plant_geo_and_bob()
    e = m.Edges()
    e.add(m.node("u", m.AETHER), m.node("u", "geo"), "unit g.service: path /x: component /x writable by aether, so aether runs as geo")
    m.reach_polkit(e, v, frozenset([GEO_ROW]))
    got = reached_by(e, m.AETHER)
    assert got and all("aether -> geo -> root" in l for l in got), "aether runs as geo, which a row exempts: %r" % got


def closure_red_a_sudo_runas_to_an_account_an_attested_row_exempts_is_red():
    v = plant_geo_and_bob({"u.rules": UNPARSED})
    m.sudo_rules = lambda n: [("geo", "(geo) ALL")] if n == "bob" else []
    e = m.Edges()
    m.reach_sudo(m.Obs(), e, v, NS(), {}, frozenset())
    m.reach_polkit(e, v, frozenset([GEO_ROW, ATTESTED_ROW]))
    o = m.Obs()
    m.exception_red(o, e, v, frozenset([GEO_ROW, ATTESTED_ROW]), frozenset([GEO_ROW, ATTESTED_ROW]))
    eq(o.rules, [], "the attested grant is the row's own")
    got = reached_by(e, "bob")
    assert got and all("bob -> geo -> root" in l for l in got), "bob acts as geo: %r" % got
    e = m.Edges()  # the attested file alone: its account's grant is in the closure too (the operator's reading, pinned by the sha256)
    v = plant_geo_and_bob({"u.rules": UNPARSED})
    m.sudo_rules = lambda n: [("geo", "(geo) ALL")] if n == "bob" else []
    m.host_read = (lambda read: lambda p, k="file": m.Got(m.READ, [n for n in read(p, k).data if n != "g.rules"], None, "") if k == "list" else read(p, k))(m.host_read)
    m.reach_sudo(m.Obs(), e, v, NS(), {}, frozenset())
    m.reach_polkit(e, v, frozenset([ATTESTED_ROW]))
    got = reached_by(e, "bob")
    assert got and all("bob -> geo -> root" in l for l in got), "bob acts as geo, granted only by the attested file: %r" % got


def closure_red_a_sudo_runas_to_an_account_a_group_row_exempts_is_red():
    row = ("syslog", "group", "adm", "4", None)
    v = plant_groups("adm:x:4:syslog\nsyslog:x:110:\n")
    m.sudo_rules = lambda n: [("syslog", "(syslog) ALL")] if n == "siy" else []
    e = m.Edges()
    honoured = m.reach_groups(e, v, None, {4: "adm"}, {m.AETHER}, frozenset([row]))
    m.reach_sudo(m.Obs(), e, v, NS(), {4: "adm"}, frozenset())
    o = m.Obs()
    m.exception_red(o, e, v, frozenset([row]), honoured)
    eq(o.rules, [], "the honoured membership is no other privilege")
    lines = m.closure_red(e, {"root"}, {m.node("g", "adm")})
    eq([l for l in lines if l.startswith("aether: principal syslog: ")], [], "the exempted account itself is not reported")
    got = [l for l in lines if l.startswith("aether: principal siy: ")]
    assert got and all("siy -> syslog -> group adm" in l for l in got), "siy acts as syslog, whose adm membership a row exempts: %r" % got


# ---- v303 B2: the reader reads the file's bytes, not a substitute: bytes that are not strict UTF-8 are Unread --------------------------------
GOOD_BYTES = GOOD.encode()


def reach_polkit_bytes_that_are_not_strict_utf8_are_unread():
    for bad in (b"\xc0\x8a", b"\xe0\x80\x8a", b"\xf0\x82\x80\xa8", b"\xff"):  # overlong LF (2 and 3 bytes), overlong U+2028 (duktape takes each as a line end), a stray byte
        for text in (GOOD_BYTES + b"// note " + bad + b" return polkit.Result.YES;\n",  # in a comment: duktape ends the comment there and runs the YES
                     rule('if (subject.user == "bo%sb") { return polkit.Result.YES; }').encode().replace(b"%s", bad)):  # in a string
            files = {"b.rules": text}

            def read(p, k="file", files=files):
                if k == "list":
                    return m.Got(m.READ, sorted(files) if p == m.POLKIT_RULE_DIRS[0] else [], None, "")
                return m.Got(m.READ, files[p.rsplit("/", 1)[1]], None, "")
            m.host_read = read
            v = NS(users={"root": (0, 0), "bob": (5, 5)}, canon=lambda n: n, canonical=lambda uid: "root", members=lambda n: [])
            raises(m.Unread, m.reach_polkit, m.Edges(), v)


def reach_polkit_an_attested_row_covers_bytes_that_are_not_strict_utf8_only_by_its_sha256():
    data = GOOD_BYTES + b"// \xc0\x8a\n"
    sha = __import__("hashlib").sha256(data).hexdigest()
    row = ("geo", "polkit", "/etc/polkit-1/rules.d/b.rules", sha, ("siy", "cto", "2026-12-10"))
    m.host_read = lambda p, k="file": m.Got(m.READ, ["b.rules"] if p == m.POLKIT_RULE_DIRS[0] else [], None, "") if k == "list" else m.Got(m.READ, data, None, "")
    v = NS(users={"root": (0, 0), "geo": (5, 5)}, canon=lambda n: n, canonical=lambda uid: "root", members=lambda n: [])
    raises(m.Unread, m.reach_polkit, m.Edges(), v, frozenset([row[:4] + (None,)]))
    eq(m.reach_polkit(m.Edges(), v, frozenset([row])), (frozenset([row]), frozenset([row])))


# ---- v303 B3: what a result MEANS: YES, AUTH_SELF and AUTH_SELF_KEEP grant; NO, AUTH_ADMIN, AUTH_ADMIN_KEEP and NOT_HANDLED do not ------------
def reach_polkit_each_result_grants_or_not_in_both_forms():
    granting = {"YES": "yes", "AUTH_SELF": "auth_self", "AUTH_SELF_KEEP": "auth_self_keep"}
    denying = {"NO": "no", "AUTH_ADMIN": "auth_admin", "AUTH_ADMIN_KEEP": "auth_admin_keep", "NOT_HANDLED": "not_handled"}
    for table, grants in ((granting, True), (denying, False)):
        for result, string in table.items():
            for form in ("polkit.Result." + result, '"%s"' % string, "'%s'" % string):
                e = m.Edges()
                m.reach_polkit(e, plant_polkit({"b.rules": 'if (subject.user == "bob") { return %s; }' % form}))
                eq(dict(e.table), {"u:bob": BOB_TO_ROOT} if grants else {}, form)


# ---- C-SWITCH-R10c1: ledger field 3 folds the exceptions file into the rows' md5 (one function, ledger_form.rows_digest) ----------------------
C15 = os.path.join(os.path.dirname(os.path.abspath(__file__)), "ledger-c15")  # cloudbb-15's installed rows, terms and ledger, copied 2026-12-10 (provisioned 12-09 at 6545c85c8)
C14 = os.path.join(os.path.dirname(os.path.abspath(__file__)), "ledger-c14")  # cloudbb-14's, copied 2026-12-10 (4 lines: seed-host, unseed, seed-host, provision at 6545c85c8)
C15_REV = "f177101a30d71415c5e8d97e6253bcb6"


def c15(name, host=None):
    with open(os.path.join(host or C15, name), "rb") as f:
        return f.read()


def plant_installed(files):
    """The host holds exactly `files` ({host path: bytes}); every other path is absent. The ledger grammar is the repo's ledger_form.py (the `trusted` seam)."""
    src = open(os.path.join(os.path.dirname(os.path.abspath(sys.argv[1])), "ledger_form.py")).read()
    m.trusted = lambda p: src if p == m.LEDGER_FORM else None
    m.host_read = lambda p, kind="file": m.Got(m.READ, files[p], None, "") if p in files else m.Got(m.ABSENT, None, None, "absent")


def c15_host(exceptions=None, field3=None, host=None):
    rows, terms = c15("host-gates.rows", host), c15("terms", host)
    ledger = c15("ledger", host) if field3 is None else (
        "2026-12-10T00:00:00Z provision %s %s %s %s\n" % (field3, __import__("hashlib").md5(terms).hexdigest(), C15_REV, "6545c85c826c785b0f4e7bc40817e170be5897df")).encode()
    files = {m.INPUTS[0]: rows, m.INPUTS[1]: terms, m.LEDGER: ledger}
    if exceptions is not None:
        files[m.EXCEPTIONS] = exceptions
    plant_installed(files)


def ledger_rules_the_c14_and_c15_ledgers_of_2026_12_09_still_match_without_exceptions():
    for host in (C14, C15):
        for exceptions in (None, b""):  # absent or empty: field 3 is the plain md5 of the rows, as every line written before the fold
            c15_host(exceptions, host=host)
            m.ledger_rules(m.Obs(), C15_REV, False)


TWO_ROWS = b"syslog group adm 4\ngeo group adm 4\n"


def folded(rows, exceptions):
    """field 3 by the ruling's own words, written apart from ledger_form: md5(rows + "\0temper-exceptions\0" + exceptions)."""
    return __import__("hashlib").md5(rows + b"\0temper-exceptions\0" + exceptions).hexdigest()


def ledger_rules_field_3_folds_the_exceptions_file_and_any_change_of_it_is_refused():
    rows = c15("host-gates.rows")
    c15_host(TWO_ROWS, folded(rows, TWO_ROWS))
    m.ledger_rules(m.Obs(), C15_REV, False)  # the line describes rows and exceptions: no refusal
    for what, now in (("a row added after the act", TWO_ROWS + b"bob group adm 4\n"), ("a row removed", b"syslog group adm 4\n"),
                      ("the file emptied", b""), ("the file removed", None)):
        c15_host(now, folded(rows, TWO_ROWS))
        try:
            m.ledger_rules(m.Obs(), C15_REV, False)
        except m.Refused as e:
            assert m.INPUTS[0] in str(e) and m.EXCEPTIONS in str(e), "%s: the refusal names neither the rows nor the exceptions file: %s" % (what, e)
        else:
            raise AssertionError("%s: not refused" % what)
    c15_host(TWO_ROWS)  # the 12-09 line (plain md5 of the rows) on a host that now holds rows: refused
    raises(m.Refused, m.ledger_rules, m.Obs(), C15_REV, False)

CHECKS = {k: v for k, v in sorted(globals().items()) if isinstance(v, types.FunctionType) and v.__module__ == "__main__" and k not in ("R", "plant_run", "raises", "eq", "plant_empty_cron", "plant_pid_ns", "plant_view", "plant_polkit", "plant_cron", "plant_admins", "plant_ledger", "six_field_line", "polkit_file_principals", "plant_exceptions", "_guarded_host_read", "plant_geo", "plant_shell", "rule", "plant_groups", "reached_by", "plant_geo_and_bob", "c15", "plant_installed", "c15_host", "folded")}

if sys.argv[2] == "--list":
    print("\n".join(CHECKS))
    sys.exit(0)
try:
    CHECKS[sys.argv[2]]()
except AssertionError as e:
    print("FAIL %s: %s" % (sys.argv[2], e))
    sys.exit(1)
print("OK")
