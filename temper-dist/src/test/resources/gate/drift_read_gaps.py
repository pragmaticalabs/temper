# Unit checks of drift-read's own functions (loaded as a module, the host planted by hand). argv: <drift-read> <check>. Prints OK, or exits 1 with why.
import importlib.machinery, importlib.util, sys, types, json, io, os, contextlib

NS = types.SimpleNamespace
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


def groups_map_skips_malformed_lines():
    m.read_text = lambda p: "bad\nwheel:x:abc:\nshort:x\nok:x:5:\n"
    eq(m.groups_map(), {5: "ok"})


def ledger_rules_empty_or_short_line_is_unread():
    for text in ("\n  \n", "a b c\n"):
        m.read_text = lambda p, t=text: t
        raises(m.Unread, m.ledger_rules, m.Obs(), {}, False)


def ledger_rules_line_of_six_fields_is_malformed():
    m.md5_nofollow = lambda p: "x"
    for text in ("a b x x x pin\n", "a b x x x\n"):
        m.read_text = lambda p, t=text: t
        raises(m.Unread, m.ledger_rules, m.Obs(), "pin", False)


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
    m.reach_units(m.Obs(), m.Edges(), NS(uid=2002, aether={"aether"}, gid=2002), None)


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


def aether_keys_command_is_unread_none_is_not():
    m.host_read = lambda p, k="file": m.Got(m.ABSENT, None, None, "gone")
    m.sshd_lines = lambda path, notes, depth=0: [("authorizedkeyscommand", "/usr/bin/keys")]
    raises(m.Unread, m.aether_keys, ACCOUNT, [])
    m.sshd_lines = lambda path, notes, depth=0: [("authorizedkeyscommand", " none ")]
    eq(m.aether_keys(ACCOUNT, []), ([("authorizedkeyscommand", " none ")], None))


def plant_login(shadow="aether:!:0:\n", keys=(None, None), getent_record=None):
    m.present = lambda p, k="stat": False
    m.read_text = lambda p: shadow
    m.getent = lambda db, key: getent_record
    m.aether_keys = lambda account, notes: (notes.append("a Match block") if keys[1] == "notes" else None) or (keys[0], None if keys[1] == "notes" else keys[1])


def aether_login_reads_shadow_from_getent_when_not_from_files():
    plant_login(getent_record="aether:!:0:")
    m.read_text = lambda p: (_ for _ in ()).throw(AssertionError("/etc/shadow read for an account of another source"))
    o = m.Obs()
    m.aether_login(o, ACCOUNT, False)
    eq(o.rules, [])


def aether_login_match_block_notes_are_unread():
    plant_login(keys=([("pubkeyauthentication", "yes")], "notes"))
    m.aether_keys = lambda account, notes: (notes.append("a Match block") or ([("pubkeyauthentication", "yes")], "/k"))
    raises(m.Unread, m.aether_login, m.Obs(), ACCOUNT, True)


def aether_login_user_at_host_pattern_is_unread():
    plant_login()
    m.aether_keys = lambda account, notes: ([("denyusers", "u@h")], "/k")
    raises(m.Unread, m.aether_login, m.Obs(), ACCOUNT, True)


def sshd_lines_unreadable_is_unread_absent_is_none():
    m.host_read = lambda p, k="file": m.Got(m.UNREADABLE, None, None, "no")
    raises(m.Unread, m.sshd_lines, "/etc/ssh/sshd_config", [])
    m.host_read = lambda p, k="file": m.Got(m.ABSENT, None, None, "gone")
    eq(m.sshd_lines("/etc/ssh/sshd_config", []), None)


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


CHECKS = {k: v for k, v in sorted(globals().items()) if isinstance(v, types.FunctionType) and v.__module__ == "__main__" and k not in ("R", "plant_run", "raises", "eq", "plant_login", "plant_empty_cron")}

if sys.argv[2] == "--list":
    print("\n".join(CHECKS))
    sys.exit(0)
try:
    CHECKS[sys.argv[2]]()
except AssertionError as e:
    print("FAIL %s: %s" % (sys.argv[2], e))
    sys.exit(1)
print("OK")
