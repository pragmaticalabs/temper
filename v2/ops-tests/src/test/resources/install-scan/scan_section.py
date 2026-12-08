"""Allowlist scan of the `temper-install controller|terms` section (C-V269-R2).

usage: python3 -I -B scan_section.py section <temper-install>   the section between the BEGIN/END markers of the real script, plus its REAL_TOOLS
       python3 -I -B scan_section.py snippet <file>             a code snippet, parsed as if it were the section

Invariant: every Call node names a callee on the allowlist below, each entry with its reason; every other callee is a violation. Nothing here is a token or a regex over
source text: the section is parsed with `ast`, so spacing, line breaks and quoting cannot hide a call. Prints one `line N: reason` per violation and `calls=<n>` last.
"""
import ast
import sys

# Name callees: root-io entry points, the wrappers over them, exception constructors, builtins that only compute, and the section's own helpers.
NAME_CALLS = {
    "rio": "the root-io entry point: every read of the trusted host and every write goes through it",
    "check": "turns a root-io answer into a result or REFUSE/FAIL; calls nothing itself",
    "read_bytes": "root-io read of one file (a link, a foreign owner or an unreadable path is REFUSE)",
    "exists": "root-io read --exists",
    "mode_of": "root-io read --mode",
    "list_names": "root-io read --list",
    "Refuse": "exception constructor", "Failed": "exception constructor",
    "int": "builtin: parse a number", "len": "builtin: length", "range": "builtin: indices", "set": "builtin: a set value", "sorted": "builtin: an ordered copy",
    "sha_arg": "section helper: argv type check", "tip_arg": "section helper: argv type check", "zip_arg": "section helper: argv type check",
    "sha256_hex": "section helper: hash of bytes", "parse_sums": "section helper: parse SHA256SUMS", "check_lib": "section helper: compare jars with sums",
    "parents_of": "section helper: path arithmetic", "archive_files": "section helper: read an archive held in memory",
    "controller_dest": "section helper: path arithmetic", "controller_source": "section helper: read-only checks before the plan",
    "check_tree": "section helper: compare an installed tree through root-io reads", "verify_installed": "section helper: read-only verification",
    "plan_controller_dir": "section helper: plan step", "act_controller_dir": "section helper: act step (writes via rio only)",
    "plan_controller_link": "section helper: plan step", "act_controller_link": "section helper: act step (writes via rio only)",
    "terms_source": "section helper: read the commit through root-io", "terms_matches": "section helper: read-only comparison",
    "plan_terms": "section helper: plan step", "act_terms": "section helper: act step (writes via rio only)", "walk": "section helper: recursion of check_tree",
    "controller_args": "section helper: argparse wiring", "controller_steps": "section helper: step table", "terms_args": "section helper: argparse wiring",
    "terms_steps": "section helper: step table",
}
# Dotted callees on a module: pure functions and constructors of the five read-only imports plus re/argparse, which the script imports above the section.
DOTTED_CALLS = {
    "os.path.basename": "pure string function", "os.path.dirname": "pure string function", "posixpath.basename": "pure string function",
    "posixpath.dirname": "pure string function", "posixpath.normpath": "pure string function", "hashlib.sha256": "pure hash",
    "zipfile.ZipFile": "reader of an in-memory archive: one positional io.BytesIO argument, no mode (checked below)", "io.BytesIO": "in-memory buffer",
    "argparse.ArgumentTypeError": "exception constructor", "re.compile": "pure regex constructor",
}
# Method callees on a value (receiver unknown to a static scan): pure readers of str, bytes, dict, set, match objects, ZipInfo, argparse.
METHODS = {
    "decode": "bytes to str", "splitlines": "str", "split": "str", "join": "str", "startswith": "str", "endswith": "str", "rstrip": "str", "group": "re match",
    "match": "compiled regex match", "get": "dict read", "items": "dict view", "keys": "dict view", "is_dir": "ZipInfo", "infolist": "ZipFile listing",
    "hexdigest": "hash result", "add_argument": "argparse wiring",
}
READ_ONLY_TOOLS = {"getent", "test", "ss", "journalctl"}  # ctx.run's first argument: a string literal from this list, each also a REAL_TOOLS key
WRITING_TOOLS = {"tee", "cp", "mv", "dd", "install", "chmod", "chown", "ln", "rm"}  # REAL_TOOLS holds none of these
IMPORTS = {"hashlib", "io", "posixpath", "zipfile", "zlib"}
CTX_NAMES = {"ctx", "c"}
LOCKED = {"REAL_TOOLS", "ROOT_IO", "LIB", "FIXED_PATH", "NAME_CALLS", "os", "sys"}  # item assignment is for a section's own local dict, never for these


def dotted(node):
    parts = []
    while isinstance(node, ast.Attribute):
        parts.append(node.attr)
        node = node.value
    if isinstance(node, ast.Name):
        parts.append(node.id)
        return ".".join(reversed(parts))
    return None


def zipfile_ok(call):
    return (len(call.args) == 1 and not call.keywords and isinstance(call.args[0], ast.Call) and dotted(call.args[0].func) == "io.BytesIO")


def run_ok(call):
    return bool(call.args) and isinstance(call.args[0], ast.Constant) and isinstance(call.args[0].value, str) and call.args[0].value in READ_ONLY_TOOLS


def scan(tree, out):
    calls = 0
    for n in ast.walk(tree):
        line = getattr(n, "lineno", 0)
        if isinstance(n, ast.Call):
            calls += 1
            f = n.func
            name = dotted(f)
            if isinstance(f, ast.Name):
                if f.id not in NAME_CALLS:
                    out.append((line, "call to %s is not on the allowlist" % f.id))
            elif isinstance(f, ast.Attribute):
                if name in DOTTED_CALLS:
                    if name == "zipfile.ZipFile" and not zipfile_ok(n):
                        out.append((line, "zipfile.ZipFile takes exactly one io.BytesIO(...) argument and no mode"))
                elif f.attr == "run":
                    if not (isinstance(f.value, ast.Name) and f.value.id in CTX_NAMES):
                        out.append((line, "%s: run is only ctx.run" % (name or "<expression>.run")))
                    elif not run_ok(n):
                        out.append((line, "ctx.run: the first argument must be a string literal naming a tool of %s" % sorted(READ_ONLY_TOOLS)))
                elif f.attr == "read":
                    if not (isinstance(f.value, ast.Name) and f.value.id == "zf"):
                        out.append((line, "%s: read is only zf.read" % (name or "<expression>.read")))
                elif f.attr not in METHODS:
                    out.append((line, "call to %s is not on the allowlist" % (name or "<expression>." + f.attr)))
            else:
                out.append((line, "the callee is an expression (%s), not a name" % type(f).__name__))
        elif isinstance(n, (ast.Import, ast.ImportFrom)):
            if isinstance(n, ast.ImportFrom):
                out.append((line, "from-import of %s" % n.module))
            else:
                for a in n.names:
                    if a.name not in IMPORTS or a.asname:
                        out.append((line, "import %s%s is not one of %s, un-aliased" % (a.name, " as " + a.asname if a.asname else "", sorted(IMPORTS))))
        elif isinstance(n, (ast.FunctionDef, ast.AsyncFunctionDef)):
            if n.name not in NAME_CALLS:
                out.append((line, "def %s is not on the allowlist" % n.name))
            if n.decorator_list:
                out.append((line, "decorator on %s (a decorator calls its target)" % n.name))
        elif isinstance(n, ast.ClassDef):
            out.append((line, "class %s" % n.name))
        elif isinstance(n, ast.Lambda):
            pass
        elif isinstance(n, ast.arg):
            if n.arg in NAME_CALLS or n.arg in ("os", "io", "re", "sys", "hashlib", "zipfile", "posixpath", "zlib", "argparse"):
                out.append((line, "parameter %s rebinds an allowlisted name" % n.arg))
        elif isinstance(n, ast.Name):
            if isinstance(n.ctx, (ast.Store, ast.Del)) and (n.id in NAME_CALLS or n.id in ("os", "io", "re", "sys", "hashlib", "zipfile", "posixpath", "zlib", "argparse")):
                out.append((line, "assignment rebinds %s" % n.id))
            if n.id.startswith("__"):
                out.append((line, "name %s" % n.id))
        elif isinstance(n, ast.Attribute):
            if isinstance(n.ctx, (ast.Store, ast.Del)):
                out.append((line, "assignment to an attribute (%s)" % n.attr))
            if n.attr.startswith("__"):
                out.append((line, "attribute %s" % n.attr))
        elif isinstance(n, ast.Subscript):
            if isinstance(n.ctx, (ast.Store, ast.Del)) and not (isinstance(n.value, ast.Name) and n.value.id not in LOCKED):
                out.append((line, "item assignment on %s" % (dotted(n.value) or "<expression>")))
        elif isinstance(n, (ast.Global, ast.Nonlocal)):
            out.append((line, "global/nonlocal"))
    return calls


def real_tools(tree, out):
    found = False
    for n in tree.body:
        if isinstance(n, ast.Assign) and any(isinstance(t, ast.Name) and t.id == "REAL_TOOLS" for t in n.targets):
            found = True
            if not isinstance(n.value, ast.Dict) or not all(isinstance(k, ast.Constant) for k in n.value.keys):
                out.append((n.lineno, "REAL_TOOLS is not a literal dict"))
                continue
            keys = {k.value for k in n.value.keys}
            for k in sorted(keys & WRITING_TOOLS):
                out.append((n.lineno, "REAL_TOOLS holds the writing tool %s" % k))
            for k in sorted(READ_ONLY_TOOLS - keys):
                out.append((n.lineno, "read-only tool %s is not in REAL_TOOLS" % k))
    if not found:
        out.append((0, "REAL_TOOLS not found"))


def main():
    mode, path = sys.argv[1], sys.argv[2]
    text = open(path, encoding="utf-8").read()
    out = []
    try:
        if mode == "section":
            begin = text.index("==== BEGIN subcommand: controller, terms")
            begin = text.rfind("\n", 0, begin) + 1
            end = text.index("==== END subcommand: controller, terms")
            offset = text.count("\n", 0, begin)
            sect = ast.parse(text[begin:end])
            real_tools(ast.parse(text), out)
        else:
            offset = 0
            sect = ast.parse(text)
    except (SyntaxError, ValueError) as e:
        print("line 0: not parseable: %s" % e)
        print("calls=0")
        return
    calls = scan(sect, out)
    for line, why in sorted(out):
        print("line %d: %s" % (line + (offset if mode == "section" and line else 0), why))
    print("calls=%d" % calls)


main()
