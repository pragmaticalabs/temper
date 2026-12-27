"""setup-builder: makes this machine a temper builder. One command on a fresh Ubuntu 24.04 server, as root:

    curl -fsSLo setup-builder <release>/setup-builder && sudo python3 setup-builder <controller-url> <certificate-sha256> <code>

The code is one-time and holds the builder's name; the controller gives it out. Nothing about the machine is asked: `temper-terms measure` reads its memory
and one formula sets every limit. This program is a zip made by ops/v2/setup/pack; it carries everything of temper's own, and what it downloads
(the Terra repository, Maven, Java) is checked against a digest it carries. Packages come from Ubuntu and Docker over apt.

Every step looks at what is there first, so after a failure the same command is run again. A run that has everything only restarts the agent.
A machine that cannot be this builder (too small, too full, already another one) is refused before the code is used.
It never replaces a Docker the machine already has, and on a machine that had none it leaves the system-wide Docker off.
Builders are replaced, not updated: there is no upgrade path here. To have a machine measured again, delete /etc/temper/terms.
Exit: 0 done, 1 refused or failed (the reason is the last line).
"""
import hashlib
import http.client
import json
import os
import platform
import pwd
import re
import secrets
import shutil
import ssl
import subprocess
import sys
import tarfile
import time
import urllib.parse
import urllib.request
import zipfile

USER = "temper"
AGENT_ENV = "/etc/temper/agent.env"
TERMS = "/etc/temper/terms"
LIB = "/usr/local/lib/temper-setup"
SEEDS = "/srv/temper"
UNIT = "temper-agent.service"
BLOCK = 65536
SETUP_DISK = 10 << 30  # GUESS, on the high side: what the packages, Java, Maven, the Terra repository and the images jobs need take
PORTS = "/etc/sysctl.d/90-temper-ports.conf"
DOCKER_PACKAGES = ("docker-ce", "docker-ce-cli", "docker-ce-rootless-extras")
# The one Docker version of every builder that had none; a machine that has Docker gets the missing packages at ITS version.
DOCKER_VERSION = "5:29.10.1-1~ubuntu.24.04~noble"
PACKAGES = ("uidmap", "slirp4netns", "passt", "git", "dbus-user-session")
CODE = re.compile(r"([a-z0-9][a-z0-9-]{0,62})\.[0-9a-f]{64}")
DIGEST = re.compile(r"[0-9a-f]{64}")


class Refused(Exception):
    pass


def say(text):
    print("setup-builder: " + text, flush=True)


def payload(name):
    with zipfile.ZipFile(os.path.dirname(os.path.abspath(__file__))) as archive:
        return archive.read("payload/" + name)


def run(*argv, stdin=None, ok=(0,)):
    """the command's stdout; a command that fails is the end of the setup"""
    done = subprocess.run(argv, input=stdin, stdout=subprocess.PIPE, stderr=subprocess.PIPE,
                          env={"PATH": "/usr/sbin:/usr/bin:/sbin:/bin", "LC_ALL": "C", "DEBIAN_FRONTEND": "noninteractive"}, cwd="/")
    if done.returncode not in ok:
        said = (done.stderr or done.stdout).decode("utf-8", "replace").strip()[-800:]
        raise Refused("`%s` failed (%d): %s" % (" ".join(argv), done.returncode, said))
    return done.stdout.decode("utf-8", "replace")


def until(what, attempts, pause, action):
    """the action's answer; tried again while it is refused, because apt's lists, a registry or a starting daemon may not be ready yet"""
    for left in range(attempts - 1, -1, -1):
        try:
            return action()
        except (Refused, OSError) as failure:
            if not left:
                raise Refused("%s: %s" % (what, failure))
            time.sleep(pause)


def read(path):
    try:
        with open(path, encoding="utf-8") as file:
            return file.read()
    except FileNotFoundError:
        return None


def land(path, text, mode=0o644, gid=0):
    """writes a root-owned file under a new name and renames it; True when the bytes are new"""
    raw = text if isinstance(text, bytes) else text.encode()
    os.makedirs(os.path.dirname(path), exist_ok=True)
    try:
        with open(path, "rb") as file:
            same = file.read() == raw
    except FileNotFoundError:
        same = False
    part = path + ".part"
    if os.path.lexists(part):
        os.unlink(part)
    with open(os.open(part, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600), "wb") as file:
        file.write(raw)
        os.fchown(file.fileno(), 0, gid)
        os.fchmod(file.fileno(), mode)
        file.flush()
        os.fsync(file.fileno())
    os.replace(part, path)
    return not same


def link(path, target):
    part = path + ".part"
    if os.path.lexists(part):
        os.unlink(part)
    os.symlink(target, part)
    os.replace(part, path)


# ---- the machine ---------------------------------------------------------------------------------------------------------------------------

def check_machine():
    if os.geteuid() != 0:
        raise Refused("run it as root (sudo)")
    release = dict(line.split("=", 1) for line in (read("/etc/os-release") or "").splitlines() if "=" in line)
    system = (release.get("ID", "").strip('"'), release.get("VERSION_ID", "").strip('"'), platform.machine())
    if system != ("ubuntu", "24.04", "x86_64"):
        raise Refused("a builder is Ubuntu 24.04 on x86_64, this is %s %s on %s" % system)
    if not os.path.exists("/sys/fs/cgroup/cgroup.controllers"):
        raise Refused("the machine does not use cgroup v2")
    dockerd = shutil.which("dockerd")  # asked of the file, not of the package's state: an interrupted install or a held package is Docker's own too
    if dockerd and not run("dpkg-query", "--search", os.path.realpath(dockerd), ok=(0, 1)).startswith("docker-ce:"):
        raise Refused("the machine has a Docker that is not Docker's own package docker-ce; temper does not replace it: remove it, or replace it by docker-ce")


def check_name(host):
    """a machine is one builder for its life: a code for another name would leave the running agent with the other's key and its own limits"""
    held = read(AGENT_ENV)
    if held is None:
        return
    # the old installer wrote the key without the name; the terms name the machine there
    named = re.findall(r"^TEMPER_AGENT_HOST=(.*)$", held, re.M) or re.findall(r'^host = "(.*)"$', read(TERMS) or "", re.M)
    if named and named[0] != host:
        raise Refused("this machine is the builder %s already; the code is for %s and was not used" % (named[0], host))


def check_disk(floor):
    """the agent takes no job while less than the floor is free where jobs write, and says so nowhere else; a first setup itself writes there too"""
    if not os.path.exists(AGENT_ENV):  # once the code is used, a run after a broken-off one has part of it on the disk already
        floor += SETUP_DISK
    for path in ("/home", payload("docker-root").decode().strip()):
        while not os.path.isdir(path):
            path = os.path.dirname(path)
        free = shutil.disk_usage(path).free
        if free < floor:
            raise Refused("%d GiB are free on the disk of %s, a builder needs %d here" % (free >> 30, path, floor >> 30))


def builder_user():
    """the account every job runs as: no password, no group but its own, one block of 65536 subordinate ids for rootless Docker"""
    try:
        account = pwd.getpwnam(USER)
    except KeyError:
        run("useradd", "--create-home", "--shell", "/bin/bash", "--password", "!", USER)
        account = pwd.getpwnam(USER)
    groups = run("id", "-Gn", USER).split()
    if groups != [USER]:
        raise Refused("the user temper must be in no group but its own, it is in: " + " ".join(groups))
    for kind in ("uid", "gid"):
        ranges = [line.split(":") for line in (read("/etc/sub" + kind) or "").splitlines() if line.count(":") == 2]
        own = [r for r in ranges if r[0] == USER]
        if not own:
            first = max([100000] + [int(start) + int(count) for _, start, count in ranges])
            run("usermod", "--add-sub%ss" % kind, "%d-%d" % (first, first + BLOCK - 1), USER)
        elif len(own) > 1 or int(own[0][2]) < BLOCK:
            raise Refused("/etc/sub%s must give temper one block of at least %d ids" % (kind, BLOCK))
    return account


# ---- the key -------------------------------------------------------------------------------------------------------------------------------

def key_for(code, url, pin):
    """the key an earlier run made for this very code, else a new one: a rerun must send the same key, the controller takes no second one for a used code"""
    mark = "# code sha256 " + hashlib.sha256(code.encode()).hexdigest()
    host = CODE.fullmatch(code).group(1)
    for path in (AGENT_ENV + ".new", AGENT_ENV):
        held = (read(path) or "").splitlines()
        if mark in held:
            key = next(line.split("=", 1)[1] for line in held if line.startswith("TEMPER_AGENT_KEY="))
            break
    else:
        key = host + "." + secrets.token_hex(32)
    return key, "\n".join([mark, "TEMPER_AGENT_KEY=" + key, "TEMPER_AGENT_HOST=" + host, "TEMPER_AGENT_CONTROLLER_URL=" + url,
                           "TEMPER_AGENT_CONTROLLER_PIN=" + pin, ""])


def enrol(url, pin, code, gid):
    """gives the controller the SHA-256 of this machine's key for the code. The key is on disk before it is sent and becomes the agent's only once the
    controller took it, so a lost answer is repeated and a refused code leaves a working key alone."""
    key, text = key_for(code, url, pin)
    land(AGENT_ENV + ".new", text, 0o640, gid)
    until("the controller at %s cannot be reached" % url, 5, 3, lambda: offer(url, pin, code, hashlib.sha256(key.encode()).hexdigest()))
    os.replace(AGENT_ENV + ".new", AGENT_ENV)


def offer(url, pin, code, key_sha256):
    address = urllib.parse.urlsplit(url)
    trust = ssl.SSLContext(ssl.PROTOCOL_TLS_CLIENT)
    trust.check_hostname = False
    trust.verify_mode = ssl.CERT_NONE  # the certificate is compared with the pin below, before anything is sent
    link_up = http.client.HTTPSConnection(address.hostname, address.port or 443, timeout=20, context=trust)
    try:
        link_up.connect()
        shown = hashlib.sha256(link_up.sock.getpeercert(binary_form=True)).hexdigest()
        if shown != pin:
            raise SystemExit("setup-builder: REFUSED: the controller at %s shows the certificate %s, not the given one; nothing was sent" % (url, shown))
        link_up.request("POST", "/agent/v1/enrol", json.dumps({"code": code, "key_sha256": key_sha256}), {"Content-Type": "application/json"})
        status = link_up.getresponse().status
    except (ssl.SSLError, http.client.HTTPException) as failure:
        raise Refused(str(failure))
    finally:
        link_up.close()
    if status in (400, 403):
        os.unlink(AGENT_ENV + ".new")
        raise SystemExit("setup-builder: REFUSED: the controller refuses the code (%d): it is used, expired or replaced; make a new one" % status)
    if status != 204:
        raise Refused("it answered %d" % status)


# ---- packages, tools, the Terra repository -------------------------------------------------------------------------------------------------

def installed(package):
    said = run("dpkg-query", "--show", "--showformat=${db:Status-Abbrev} ${Version}", package, ok=(0, 1)).split()
    return said[1] if len(said) == 2 and said[0] in ("ii", "hi") else None  # hi: installed, and held at its version


def packages():
    # Before the look at what is installed: a Docker of the machine's own whose upgrade was broken off is finished, not taken for none and replaced.
    # A new server runs its own apt for some minutes after its first start: 10 minutes for its lock, which dpkg does not wait for itself.
    until("what an interrupted run left half installed cannot be finished", 60, 10, lambda: run("dpkg", "--configure", "-a"))
    version = installed("docker-ce")
    wanted = [p for p in PACKAGES if not installed(p)] + ["%s=%s" % (p, version or DOCKER_VERSION) for p in DOCKER_PACKAGES if not installed(p)]
    if not wanted:
        return
    # A setup masks before it installs, so what is there in part and not masked is the machine's own; dpkg cannot finish one that broke off while it unpacked.
    if not version and run("dpkg-query", "--show", "--showformat=${db:Status-Abbrev}", "docker-ce", ok=(0, 1))[1:2] not in ("", "n", "c") \
            and run("systemctl", "show", "-p", "LoadState", "--value", "docker.service").strip() != "masked":
        raise Refused("the machine's own docker-ce is half installed; repair it (apt-get install --reinstall docker-ce) or remove it, then run this again")
    if not version:  # masked before the package comes, so its first start does not happen: only temper's rootless daemon runs here
        run("systemctl", "mask", "docker.service", "docker.socket")
    if any(p.startswith("docker") for p in wanted) and not docker_source():
        key = fetched("https://download.docker.com/linux/ubuntu/gpg")
        land("/etc/apt/keyrings/temper-docker.asc", key)
        land("/etc/apt/sources.list.d/temper-docker.list",
             "deb [arch=amd64 signed-by=/etc/apt/keyrings/temper-docker.asc] https://download.docker.com/linux/ubuntu noble stable\n")
    until("the package lists cannot be read", 60, 10, lambda: run("apt-get", "update", "--error-on=any"))
    run("apt-get", "-o", "DPkg::Lock::Timeout=600", "install", "-y", "--no-install-recommends", *wanted)


def docker_source():
    folder = "/etc/apt/sources.list.d"
    texts = [read("/etc/apt/sources.list")] + [read(os.path.join(folder, name)) for name in os.listdir(folder)]
    return any("download.docker.com" in line for text in texts if text for line in text.splitlines() if not line.lstrip().startswith("#"))


def fetched(url, algorithm=None, digest=None, to=None):
    """the bytes at the url, or with `to` a file of them; with a digest they are used only when they match it"""
    def once():
        summed = hashlib.new(algorithm or "sha256")
        with urllib.request.urlopen(url, timeout=60) as answer:
            if to is None:
                return answer.read()
            with open(to, "wb") as file:
                while chunk := answer.read(1 << 20):
                    summed.update(chunk)
                    file.write(chunk)
        if summed.hexdigest() != digest:
            raise Refused("its %s is %s, not %s" % (algorithm, summed.hexdigest(), digest))
        return None
    return until("cannot download " + url, 3, 5, once)


def unpacked(url, algorithm, digest, target, single):
    """the tar at the url as the directory `target`, which appears whole or not at all. `single`: the tar's one top directory is that directory."""
    if os.path.isdir(target):
        return
    say("downloading " + url.rsplit("/", 1)[1])
    stage = os.path.join(os.path.dirname(target), ".setup-" + os.path.basename(target))
    shutil.rmtree(stage, ignore_errors=True)
    os.makedirs(stage + "/tree")
    fetched(url, algorithm, digest, stage + "/tar")
    with tarfile.open(stage + "/tar") as archive:
        archive.extractall(stage + "/tree", filter="data")
    if single and os.listdir(stage + "/tree") != [os.path.basename(target)]:
        raise Refused("%s does not hold the one directory %s" % (url, os.path.basename(target)))
    os.chmod(stage + "/tree", 0o755)
    os.rename(stage + "/tree" + ("/" + os.path.basename(target) if single else ""), target)
    shutil.rmtree(stage)


def tools():
    """Maven and Java as ops/v2/provision/toolchain names them; returns the java the agent runs on"""
    rows = [line.split() for line in payload("toolchain").decode().splitlines() if line and not line.startswith("#")]
    root = next(row[1] for row in rows if row[0] == "root")
    named = {row[0]: row[1:] for row in rows if row[0] in ("maven", "java")}
    os.makedirs(root, exist_ok=True)
    for name, url, digest in named.values():
        unpacked(url, *digest.split(":"), os.path.join(root, name), True)
    java = os.path.join(root, named["java"][0], "bin/java")
    run(java, "-version")
    run("env", "JAVA_HOME=" + os.path.dirname(os.path.dirname(java)), os.path.join(root, named["maven"][0], "bin/mvn"), "-v")
    return java


def seeds(release):
    os.makedirs(SEEDS + "/m2-seed-empty", exist_ok=True)
    name = "m2-seed-terra-" + release["pin"][:12]
    unpacked(release["terra-url"], "sha256", release["terra-sha256"], os.path.join(SEEDS, name), False)
    link(SEEDS + "/m2-seed-terra", name)


# ---- the limits ----------------------------------------------------------------------------------------------------------------------------

def terms(host):
    """the machine's terms file, measured once; returns a reader of its figures"""
    program = LIB + "/temper-terms"
    if 'host = "%s"' % host not in (read(TERMS) or "").splitlines():  # none yet, or left by a run whose code was refused
        land(TERMS, run("python3", "-I", program, "measure", host))
    run("python3", "-I", program, "check")
    return lambda *words: int(run("python3", "-I", program, *words))


def slices(uid, figure):
    """what keeps the parts of the machine apart: temper's jobs, the logins and the system each under a memory limit of their own"""
    units = "/etc/systemd/system/"
    land(units + "temper.slice", "[Unit]\nDescription=temper: its agent, its Docker and its jobs\n\n[Slice]\nMemoryMax=%d\nMemorySwapMax=0\n"
         % figure("derive", "q"))
    land(units + "user@%d.service.d/90-temper.conf" % uid,
         "[Service]\nSlice=temper.slice\nDelegate=yes\nOOMScoreAdjust=-950\nManagedOOMMemoryPressure=auto\n")
    land(units + "user.slice.d/90-temper.conf", "[Slice]\nMemoryMax=%d\n" % figure("get", "L"))
    land(units + "user-%d.slice.d/90-temper.conf" % uid, "[Slice]\nMemoryMax=%d\n" % figure("get", "t_L"))
    land(units + "system.slice.d/90-temper.conf", "[Slice]\nMemoryMax=%d\nMemoryMin=%d\n" % (figure("get", "S"), figure("get", "S_min")))
    land(PORTS, "net.ipv4.ip_local_port_range = 49152 60999\n")  # the lower half is Docker's (dockerd-narrow)
    run("sysctl", "-p", PORTS)
    run("systemctl", "daemon-reload")


# ---- what runs as temper -------------------------------------------------------------------------------------------------------------------

class Temper:
    """the user temper and its own systemd. Everything below its home is written as temper, so a link there leads root nowhere."""

    def __init__(self, account):
        self.uid, self.home = account.pw_uid, account.pw_dir
        self.runtime = "/run/user/%d" % self.uid

    def run(self, *argv, stdin=None, ok=(0,)):
        return run("setpriv", "--reuid", USER, "--regid", USER, "--init-groups", "env", "HOME=" + self.home, "USER=" + USER,
                   "XDG_RUNTIME_DIR=" + self.runtime, "DBUS_SESSION_BUS_ADDRESS=unix:path=%s/bus" % self.runtime, *argv, stdin=stdin, ok=ok)

    def systemctl(self, *words):
        return self.run("systemctl", "--user", *words)

    def docker(self, *words):
        return self.run("docker", "-H", "unix://%s/docker.sock" % self.runtime, *words)

    def write(self, path, text, mode="644"):
        raw = text if isinstance(text, bytes) else text.encode()
        self.run("sh", "-c", 'mkdir -p "$(dirname "$1")" && rm -f "$1.part" && cat > "$1.part" && chmod "$2" "$1.part" && mv -T "$1.part" "$1"',
                 "sh", self.home + "/" + path, mode, stdin=raw)

    def manager(self):
        """temper's systemd runs without a login, inside temper.slice"""
        run("loginctl", "enable-linger", USER)
        service = "user@%d.service" % self.uid
        run("systemctl", "start", service)
        group = run("systemctl", "show", "-p", "ControlGroup", "--value", service).strip()
        if not group.startswith("/temper.slice/"):
            run("systemctl", "restart", service)
        self.systemctl("daemon-reload")

    def said(self, unit):
        return run("journalctl", "-n", "25", "--no-pager", "-o", "cat", "_SYSTEMD_USER_UNIT=" + unit, "+", "USER_UNIT=" + unit)


def rootless_docker(temper):
    root = payload("docker-root").decode().strip()
    os.makedirs(root, exist_ok=True)
    os.chown(root, temper.uid, pwd.getpwnam(USER).pw_gid)
    os.chmod(root, 0o700)
    new = land(LIB + "/dockerd-narrow", payload("dockerd-narrow"), 0o755)
    new |= land(LIB + "/busctl-shim/busctl", payload("busctl"), 0o755)
    units = "/etc/systemd/user/"
    new |= land(units + "temper-docker.service", """[Unit]
Description=temper rootless docker
ConditionUser=temper

[Service]
ExecStart=/usr/bin/dockerd-rootless.sh --data-root %s --exec-opt native.cgroupdriver=systemd --bip=10.212.0.1/24 --default-address-pool base=10.213.0.0/16,size=24
OOMScoreAdjust=-950
Environment=DOCKERD_ROOTLESS_ROOTLESSKIT_NET=slirp4netns
Environment=DOCKERD=%s/dockerd-narrow
Environment=PATH=%s/busctl-shim:/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin

[Install]
WantedBy=default.target
""" % (root, LIB, LIB))
    os.makedirs(units + "default.target.wants", exist_ok=True)
    link(units + "default.target.wants/temper-docker.service", "../temper-docker.service")
    temper.systemctl("daemon-reload")
    temper.systemctl("restart" if new else "start", "temper-docker.service")
    try:
        until("temper's Docker does not answer", 60, 2, lambda: temper.docker("info"))
    except Refused as failure:
        raise Refused("%s; its log ends with:\n%s" % (failure, temper.said("temper-docker.service")))


def agent(temper, tip, java, figure):
    folder = ".temper/agent-" + tip
    temper.write(folder + "/agent.jar", payload("agent.jar"), "444")
    temper.write(folder + "/job.sh", payload("job.sh"), "555")
    temper.write(folder + "/temper-terms", payload("temper-terms"), "555")
    temper.run("sh", "-c", 'cd "$HOME/.temper" && mkdir -p -m 700 out && ln -sfn "$1" agent', "sh", "agent-" + tip)
    temper.write(".temper/agent-limits.env", "TEMPER_AGENT_XMX=%d\nTEMPER_AGENT_GIT_MAX=%d\n" % (figure("derive", "agent", "xmx"), figure("derive", "agent", "git_max")))
    units = ".config/systemd/user/"
    temper.write(units + "temper-git.slice", "[Unit]\nDescription=git of the temper agent\n\n[Slice]\nMemoryMax=infinity\nMemorySwapMax=0\n")
    temper.write(units + UNIT + ".d/10-limits.conf", "[Service]\nMemoryMax=%d\n" % figure("derive", "agent", "memory_max"))
    temper.write(units + UNIT, unit(java))
    temper.systemctl("daemon-reload")
    temper.systemctl("enable", UNIT)
    temper.systemctl("stop", UNIT)
    temper.run("systemctl", "--user", "reset-failed", UNIT, ok=(0, 1))  # the restarts of an earlier, broken run do not count below
    temper.systemctl("start", UNIT)
    time.sleep(12)  # past the unit's RestartSec, so an agent that dies at once is seen
    state = temper.systemctl("show", "-p", "ActiveState", "-p", "NRestarts", UNIT).split()
    if sorted(state) != ["ActiveState=active", "NRestarts=0"]:
        raise Refused("the agent does not stay up (%s): %s" % (" ".join(state), temper.said(UNIT)))


def unit(java):
    """the agent's unit on this machine's Java; the key check of the old installer has no key files to check here"""
    lines = payload(UNIT).decode().splitlines(True)
    kept = [line.replace("ExecStart=/usr/bin/java ", "ExecStart=%s " % java) for line in lines if not line.endswith("/temper-keys check agent\n")]
    return "".join(kept)


def main(argv):
    if len(argv) != 3 or not CODE.fullmatch(argv[2]) or not DIGEST.fullmatch(argv[1]) or not re.fullmatch(r"https://[A-Za-z0-9.:\[\]-]+", argv[0]):
        raise Refused("usage: sudo python3 setup-builder https://<controller> <its certificate's sha256> <code>")
    url, pin, code = argv
    os.umask(0o022)
    host = CODE.fullmatch(code).group(1)
    release = dict(line.split(" ", 1) for line in payload("release").decode().splitlines())
    check_machine()
    check_name(host)
    say("1/6 measuring the machine, then asking the controller to take it as " + host)
    land(LIB + "/temper-terms", payload("temper-terms"), 0o755)
    figure = terms(host)
    check_disk(figure("get", "disk_floor"))
    account = builder_user()
    enrol(url, pin, code, account.pw_gid)
    say("2/6 packages")
    packages()
    say("3/6 Maven, Java and the Terra repository")
    java = tools()
    seeds(release)
    say("4/6 the limits")
    slices(account.pw_uid, figure)
    temper = Temper(account)
    temper.manager()
    say("5/6 Docker for temper's jobs")
    rootless_docker(temper)
    say("6/6 the agent")
    agent(temper, release["tip"], java, figure)
    say("DONE: %s runs the agent of %s with %d MiB for jobs. It takes no jobs until it is opened at the controller."
        % (host, release["tip"][:12], figure("derive", "q") >> 20))


if __name__ == "__main__":
    try:
        main(sys.argv[1:])
    except (Refused, OSError) as failure:
        print("setup-builder: REFUSED: %s" % failure, file=sys.stderr)
        sys.exit(1)
