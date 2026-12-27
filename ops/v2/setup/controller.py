"""setup-controller: makes this machine the temper controller, or brings the controller it already runs to this release. One command on Ubuntu 24.04, as root:

    curl -fsSLo setup-controller <release>/setup-controller && sudo python3 setup-controller <public address>

The address is the name or IPv4 address builders and the CLI reach this machine at. This program is a zip made by ops/v2/setup/pack; it carries the
controller, downloads Java against a digest it carries, and takes PostgreSQL from Ubuntu. What it makes once and then keeps: the keys and the database
password (/etc/temper/temperd.env), the certificate (/etc/temper/tls) and the database.

Every step looks at what is there first, so after a failure the same command is run again. An update writes a database dump first, because the new release
may change the tables and there is no way back from that but the dump. A dump is also written every night and the last 14 are kept, ON THIS MACHINE: they
undo a mistake, they do not survive the loss of the server. To put one back: stop temperd, then as postgres
`pg_restore --clean --if-exists --dbname temper <dump>`, then start temperd.

The firewall lets in ssh on port 22 and the controller on 8443, nothing else. No key is printed; the CLI's file is /etc/temper/client.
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
# one dump of the controller's database; the last 14 are kept
set -eu
umask 077
cd %s
pg_dump --format=custom --file=.part temper
mv .part "temper-$(date -u +%%Y%%m%%dT%%H%%M%%SZ).dump"
ls -1 temper-*.dump | sort -r | tail -n +15 | xargs -r rm --
""" % BACKUPS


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
        as_postgres("createdb", "--owner", "temper", "--template", "template0", "--encoding", "UTF8", "--locale", "C.UTF-8", "temper")


def backups():
    os.makedirs(BACKUPS, exist_ok=True)
    shutil.chown(BACKUPS, "postgres", "postgres")
    os.chmod(BACKUPS, 0o700)
    land(LIB + "/temper-backup", BACKUP, 0o755)
    land(UNITS + "temper-backup.service", "[Unit]\nDescription=temper: a dump of the controller's database\nAfter=postgresql.service\n\n"
         "[Service]\nType=oneshot\nUser=postgres\nExecStart=%s/temper-backup\n" % LIB)
    land(UNITS + "temper-backup.timer", "[Unit]\nDescription=temper: a nightly dump of the controller's database\n\n"
         "[Timer]\nOnCalendar=*-*-* 03:10:00 UTC\nPersistent=true\n\n[Install]\nWantedBy=timers.target\n")
    run("systemctl", "daemon-reload")
    run("systemctl", "enable", "--now", "temper-backup.timer")


def firewall():
    run("ufw", "allow", "22/tcp")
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
    new = land(UNITS + UNIT, unit(java))
    if before not in (None, target):
        say("a dump of the database before the update")
        run("systemctl", "stop", UNIT)
        run("systemctl", "start", "temper-backup.service")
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
