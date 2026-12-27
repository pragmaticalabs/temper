"""What setup-builder and setup-controller share: how they run commands, write files, download and reach the controller."""
import hashlib
import http.client
import os
import platform
import shutil
import ssl
import subprocess
import sys
import tarfile
import time
import urllib.parse
import urllib.request
import zipfile

PROGRAM = os.path.basename(sys.argv[0])
LIB = "/usr/local/lib/temper-setup"


class Refused(Exception):
    pass


def say(text):
    print("%s: %s" % (PROGRAM, text), flush=True)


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


def check_machine():
    if os.geteuid() != 0:
        raise Refused("run it as root (sudo)")
    release = dict(line.split("=", 1) for line in (read("/etc/os-release") or "").splitlines() if "=" in line)
    system = (release.get("ID", "").strip('"'), release.get("VERSION_ID", "").strip('"'), platform.machine())
    if system != ("ubuntu", "24.04", "x86_64"):
        raise Refused("it must be Ubuntu 24.04 on x86_64, this is %s %s on %s" % system)


def installed(package):
    said = run("dpkg-query", "--show", "--showformat=${db:Status-Abbrev} ${Version}", package, ok=(0, 1)).split()
    return said[1] if len(said) == 2 and said[0] in ("ii", "hi") else None  # hi: installed, and held at its version


def finish_broken_off():
    """what an interrupted run of apt left unpacked. A new server runs its own apt for some minutes after its first start: 10 minutes for its lock, which dpkg does
    not wait for itself."""
    until("what an interrupted run left half installed cannot be finished", 60, 10, lambda: run("dpkg", "--configure", "-a"))


def install(wanted):
    """packages from apt"""
    finish_broken_off()
    until("the package lists cannot be read", 60, 10, lambda: run("apt-get", "update", "--error-on=any"))
    run("apt-get", "-o", "DPkg::Lock::Timeout=600", "install", "-y", "--no-install-recommends", *wanted)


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


def tool(kind, program):
    """the program of the one version ops/v2/provision/toolchain names for `kind`, downloaded when the machine lacks it"""
    rows = [line.split() for line in payload("toolchain").decode().splitlines() if line and not line.startswith("#")]
    root = next(row[1] for row in rows if row[0] == "root")
    name, url, digest = next(row[1:] for row in rows if row[0] == kind)
    os.makedirs(root, exist_ok=True)
    unpacked(url, *digest.split(":"), os.path.join(root, name), True)
    return os.path.join(root, name, program)


def connected(url, pin):
    """an open connection to the controller that shows the certificate with this SHA-256; with another one the setup ends and nothing is sent"""
    address = urllib.parse.urlsplit(url)
    trust = ssl.SSLContext(ssl.PROTOCOL_TLS_CLIENT)
    trust.check_hostname = False
    trust.verify_mode = ssl.CERT_NONE  # the certificate is compared with the pin below, before anything is sent
    link_up = http.client.HTTPSConnection(address.hostname, address.port or 443, timeout=20, context=trust)
    link_up.connect()
    shown = hashlib.sha256(link_up.sock.getpeercert(binary_form=True)).hexdigest()
    if shown != pin:
        link_up.close()
        raise SystemExit("%s: REFUSED: the controller at %s shows the certificate %s, not the given one; nothing was sent" % (PROGRAM, url, shown))
    return link_up


def status_of(url, pin, method, path, body=None):
    try:
        link_up = connected(url, pin)
        try:
            link_up.request(method, path, body, {"Content-Type": "application/json"} if body else {})
            return link_up.getresponse().status
        finally:
            link_up.close()
    except (ssl.SSLError, http.client.HTTPException) as failure:
        raise Refused(str(failure))


def ended(main):
    """runs a setup; the reason of a refusal is its last line"""
    try:
        main(sys.argv[1:])
    except (Refused, OSError) as failure:
        print("%s: REFUSED: %s" % (PROGRAM, failure), file=sys.stderr)
        sys.exit(1)
