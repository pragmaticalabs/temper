"""setup-controller: makes this machine the temper controller, or brings the controller it already runs to this release. One command on Ubuntu 24.04, as root:

    curl -fsSLo setup-controller <release>/setup-controller && sudo python3 setup-controller <public address>

The address is the name or IPv4 address builders and the CLI reach this machine at. This program is a zip made by ops/v2/setup/pack; it carries the
controller, downloads Java against a digest it carries, and takes PostgreSQL from Ubuntu. What it makes once and then keeps: the keys and the database
password (/etc/temper/temperd.env), the certificate (/etc/temper/tls) and the database.

Every step looks at what is there first, so after a failure the same command is run again. An update writes a database dump first, because the new release
may change the tables and there is no way back from that but the dump. A dump is also written every night and the last 14 are kept, fewer when the disk is
short, ON THIS MACHINE, in /var/backups/temper: they undo a mistake, they do not survive the loss of the server. Nobody is told of a night without one:
`systemctl status temper-backup`.
To put one back: `sudo /usr/local/lib/temper-setup/temper-restore <dump>`, which stops the controller and replaces the whole database, so all that came after
the dump is lost. Then start this release again (`sudo systemctl enable --now temperd`), or run the older release's setup-controller to go back to that.

The firewall lets in ssh, on the ports it listens on now, and the controller on 8443; it adds nothing else. No key is printed; the CLI's file is /etc/temper/client.
Exit: 0 done, 1 refused or failed (the reason is the last line).
"""
import hashlib
import os
import pwd
import re
import secrets
import shutil
import ssl
import zipfile

from machine import LIB, Refused, check_machine, ended, install, installed, land, link, payload, read, run, say, status_of, tool, until

PORT = 8443
ENV = "/etc/temper/temperd.env"
CLIENT = "/etc/temper/client"
TLS = "/etc/temper/tls"
SRV = "/srv/temper"
CURRENT = SRV + "/controller"
BACKUPS = "/var/backups/temper"
UNITS = "/etc/systemd/system/"
UNIT = "temperd.service"
KEYS = ("TUNNEL", "SUBMIT", "ADMIN")
ADDRESS = re.compile(r"[A-Za-z0-9]([A-Za-z0-9.-]*[A-Za-z0-9])?")

BACKUP = """#!/bin/sh
# one dump of the controller's database; the last 14 are kept. PostgreSQL writes to the same disk and must not run out of it: a dump is made only where twice
# the database's size is free (the dump is about as large as the database at most), and older dumps go first, all but the newest,
# but only when that makes the room.
set -eu
umask 077
cd %s
rm -f .part
trap 'rm -f .part' EXIT
need=$(( $(psql -tAc "SELECT pg_database_size('temper')" temper) * 2 ))
older=$(ls -1 | grep '^temper-.*[.]dump$' | sort | head -n -1)
spare=$(for old in $older; do stat -c %%s "$old"; done | awk '{ sum += $1 } END { printf "%%.0f", sum }')
enough() { [ $(( $(df --output=avail -B1 . | tail -n 1) + $1 )) -ge "$need" ]; }
enough "$spare" || { echo "no dump: less than $need bytes are free, also without the older dumps" >&2; exit 1; }
for old in $older; do
    enough 0 || rm -- "$old"
done
enough 0 || { echo "no dump: less than $need bytes are free" >&2; exit 1; }
pg_dump --format=custom --file=.part temper
mv .part "temper-$(date -u +%%Y%%m%%dT%%H%%M%%SZ).dump"
ls -1 temper-*.dump | sort -r | tail -n +15 | xargs -r rm --
""" % BACKUPS

CREATED = "--owner temper --template template0 --encoding UTF8 --locale C.UTF-8"

RESTORE = """#!/bin/sh
# temper-restore <dump>: the controller's database becomes what the dump holds; all that came after it is lost. The controller stays stopped.
# The dump is read into a database of its own first, so a broken one changes nothing. That one
# lies beside the present database: twice the present size must be free for it. MARKED GUESS: a dump's own size does not tell how large it becomes.
set -eu
[ $# = 1 ] && [ -f "$1" ] || { echo "usage: temper-restore <dump>" >&2; exit 1; }
pg() { ( cd / && exec setpriv --reuid postgres --regid postgres --init-groups "$@" ); }
pg dropdb --if-exists temper_restored
need=$(( $(pg psql -tAc "SELECT pg_database_size('temper')" temper) * 2 ))
[ "$(df --output=avail -B1 /var/lib/postgresql | tail -n 1)" -ge "$need" ] || { echo "nothing was changed: less than $need bytes are free" >&2; exit 1; }
trap 'pg dropdb --if-exists temper_restored 2>/dev/null' EXIT
pg createdb %s temper_restored
pg pg_restore --exit-on-error --dbname temper_restored < "$1"
systemctl stop temperd.service temper-backup.service
pg dropdb --if-exists temper_replaced
pg psql -qv ON_ERROR_STOP=1 --single-transaction -c "ALTER DATABASE temper RENAME TO temper_replaced" -c "ALTER DATABASE temper_restored RENAME TO temper" postgres
systemctl --quiet disable temperd.service  # a reboot must not start the present release on it; the setup enables what it starts
pg dropdb temper_replaced
echo "the database is the dump's now; the controller is stopped"
""" % CREATED


def user():
    """the account the controller runs as; returns its group"""
    try:
        return pwd.getpwnam("temperd").pw_gid
    except KeyError:
        run("useradd", "--system", "--user-group", "--no-create-home", "--shell", "/usr/sbin/nologin", "temperd")
        return pwd.getpwnam("temperd").pw_gid


def settings():
    """the keys and the database password, made once: a second run, and every update, keeps them"""
    if read(ENV) is None:
        password = secrets.token_hex(32)
        land(ENV, "".join("TERRA_API_KEYS__%s__KEY=%s\n" % (name, secrets.token_hex(32)) for name in KEYS)
             + "TERRA_DATABASE__JDBC_URL=jdbc:postgresql://127.0.0.1:5432/temper?user=temper&password=%s\n" % password, 0o600)
    return dict(line.split("=", 1) for line in read(ENV).splitlines() if line)


def certificate(gid):
    """a self-signed certificate, made once; returns the SHA-256 that builders and the CLI compare it with, which is all they trust"""
    key, shown = TLS + "/key.pem", TLS + "/cert.pem"
    os.makedirs(TLS, exist_ok=True)
    if not os.path.exists(shown):  # the certificate lands last: without it a half-made pair is made again
        run("openssl", "req", "-x509", "-newkey", "rsa:3072", "-nodes", "-days", "7300", "-subj", "/CN=temper", "-keyout", key + ".part", "-out", shown + ".part")
        os.chown(key + ".part", 0, gid)
        os.chmod(key + ".part", 0o640)
        os.replace(key + ".part", key)
        os.replace(shown + ".part", shown)
    return hashlib.sha256(ssl.PEM_cert_to_DER_cert(read(shown))).hexdigest()


def as_postgres(*argv, stdin=None):
    return run("setpriv", "--reuid", "postgres", "--regid", "postgres", "--init-groups", *argv, stdin=stdin)


def database(url):
    """Ubuntu's PostgreSQL listens on this machine only; the role and the database are temper's own"""
    password = url.rsplit("password=", 1)[1]
    run("systemctl", "enable", "--now", "postgresql")
    until("PostgreSQL does not answer", 30, 2, lambda: as_postgres("pg_isready", "-q", "-p", "5432"))
    if not as_postgres("psql", "-tAc", "SELECT 1 FROM pg_roles WHERE rolname = 'temper'").strip():
        as_postgres("createuser", "temper")
    as_postgres("psql", "-qv", "ON_ERROR_STOP=1", stdin=("ALTER ROLE temper PASSWORD '%s';\n" % password).encode())  # by stdin: argv is public
    if not as_postgres("psql", "-tAc", "SELECT 1 FROM pg_database WHERE datname = 'temper'").strip():
        as_postgres("createdb", *CREATED.split(), "temper")


def backups():
    os.makedirs(BACKUPS, exist_ok=True)
    shutil.chown(BACKUPS, "postgres", "postgres")
    os.chmod(BACKUPS, 0o700)
    land(LIB + "/temper-backup", BACKUP, 0o755)
    land(LIB + "/temper-restore", RESTORE, 0o755)
    land(UNITS + "temper-backup.service", "[Unit]\nDescription=temper: a dump of the controller's database\nAfter=postgresql.service\n\n"
         "[Service]\nType=oneshot\nUser=postgres\nExecStart=%s/temper-backup\n" % LIB)
    land(UNITS + "temper-backup.timer", "[Unit]\nDescription=temper: a nightly dump of the controller's database\n\n"
         "[Timer]\nOnCalendar=*-*-* 03:10:00 UTC\nPersistent=true\n\n[Install]\nWantedBy=timers.target\n")
    run("systemctl", "daemon-reload")
    run("systemctl", "enable", "--now", "temper-backup.timer")


def ssh_ports():
    """where this machine takes ssh now; an address of the machine itself is a session's forwarding, not a way in"""
    heard = [line.split()[3] for line in run("ss", "-Hltnp").splitlines() if '"sshd"' in line]
    heard += re.findall(r"^Listen=(\S+) \(Stream\)", run("systemctl", "show", "-p", "Listen", "ssh.socket"), re.M)  # Ubuntu's sshd starts at the first login
    outside = [address.rsplit(":", 1)[-1] for address in heard if not address.startswith(("127.", "[::1]"))]
    return sorted(port for port in set(outside) if port.isdigit()) or ["22"]


def firewall():
    for port in ssh_ports():
        run("ufw", "allow", port + "/tcp")
    run("ufw", "allow", "%d/tcp" % PORT)
    run("ufw", "--force", "enable")


def unpacked_controller(tip):
    """the release's directory, which appears whole or not at all"""
    target = SRV + "/controller-" + tip
    if not os.path.isdir(target):
        stage = SRV + "/.setup-controller"
        shutil.rmtree(stage, ignore_errors=True)
        os.makedirs(stage)
        land(stage + ".zip", payload("controller.zip"))
        with zipfile.ZipFile(stage + ".zip") as archive:
            archive.extractall(stage)
        os.unlink(stage + ".zip")
        os.rename(stage, target)
    return target


def unit(java):
    """Half of the machine's memory at most, a quarter for Java's heap (guesses: nothing else but PostgreSQL runs here)."""
    memory = os.sysconf("SC_PAGE_SIZE") * os.sysconf("SC_PHYS_PAGES")
    return """[Unit]
Description=temper controller
After=network-online.target postgresql.service
Wants=network-online.target postgresql.service

[Service]
User=temperd
EnvironmentFile=%s
Environment=TERRA_HTTP__TLS_CERTIFICATE=%s/cert.pem
Environment=TERRA_HTTP__TLS_KEY=%s/key.pem
Environment=JAVA_HOME=%s
Environment="JAVA_OPTS=-XX:+UseCompactObjectHeaders -Xmx%d"
WorkingDirectory=%s
ExecStart=/bin/sh %s/bin/terra
MemoryMax=%d
OOMScoreAdjust=-900
NoNewPrivileges=yes
ProtectSystem=strict
ProtectHome=yes
PrivateTmp=yes
Restart=on-failure
RestartSec=5

[Install]
WantedBy=multi-user.target
""" % (ENV, TLS, TLS, os.path.dirname(os.path.dirname(java)), memory // 4, CURRENT, CURRENT, memory // 2)


def start(target, java, pin):
    before = os.path.realpath(CURRENT) if os.path.islink(CURRENT) else None
    if before not in (None, target):
        say("a dump of the database before the update")
        ran = run("systemctl", "show", "-p", "ActiveState", "--value", UNIT).strip() in ("active", "activating")
        run("systemctl", "stop", UNIT)
        try:
            run("systemctl", "start", "temper-backup.service")
        except Refused:
            if ran:  # a stopped one may stand before a database put back from a dump, whose tables it would change again
                run("systemctl", "enable", "--now", UNIT)
            raise Refused("the change of the release needs a dump and none could be written; the old controller %s. The dump's log ends with:\n"
                          % ("runs again" if ran else "stays stopped") + run("journalctl", "-n", "10", "--no-pager", "-o", "cat", "-u", "temper-backup.service"))
    new = land(UNITS + UNIT, unit(java))
    link(CURRENT, target)
    run("systemctl", "daemon-reload")
    run("systemctl", "enable", UNIT)
    run("systemctl", "restart" if new or before != target else "start", UNIT)
    try:
        until("the controller does not become ready", 60, 2, lambda: ready(pin))
    except Refused as failure:
        raise Refused("%s; its log ends with:\n%s" % (failure, run("journalctl", "-n", "25", "--no-pager", "-o", "cat", "-u", UNIT)))


def ready(pin):
    status = status_of("https://127.0.0.1:%d" % PORT, pin, "GET", "/__terra/health/ready")
    if status != 200:
        raise Refused("its health answers %d" % status)


def main(argv):
    if len(argv) != 1 or not ADDRESS.fullmatch(argv[0]):
        raise Refused("usage: sudo python3 setup-controller <the public name or IPv4 address of this machine>")
    os.umask(0o022)
    check_machine()
    tip = payload("tip").decode().strip()
    say("1/5 packages")
    missing = [package for package in ("postgresql", "ufw", "openssl") if not installed(package)]
    if missing:
        install(missing)
    say("2/5 Java and the controller")
    java = tool("java", "bin/java")
    target = unpacked_controller(tip)
    env = settings()
    pin = certificate(user())
    say("3/5 the database and its backups")
    database(env["TERRA_DATABASE__JDBC_URL"])
    backups()
    say("4/5 the firewall")
    firewall()
    say("5/5 the controller")
    start(target, java, pin)
    land(CLIENT, "url=https://%s:%d\nkey=%s\npin=%s\n" % (argv[0], PORT, env["TERRA_API_KEYS__ADMIN__KEY"], pin), 0o600)
    say("DONE: the controller %s answers at https://%s:%d. On your own computer:\n"
        "  (umask 077; mkdir -p ~/.config/temper && ssh root@%s cat %s > ~/.config/temper/controller)\n"
        "  temper admin repo add <owner>/<name> <its https address>\n"
        "  temper builder add <name>" % (tip[:12], argv[0], PORT, argv[0], CLIENT))


if __name__ == "__main__":
    ended(main)
