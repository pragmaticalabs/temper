"""Allowlist scan of the whole `temper-install` file (C-V269-R3).

usage: python3 -I -B scan_install.py <temper-install>

Invariant: temper-install has ONE effect channel, root-io. Nothing here is a token or a regex over source text: the file is parsed with `ast` and EVERY node is
checked, fail-closed. A node type off NODES, a Name or Attribute LOAD off the allowlists below, a parse failure, a non-UTF-8 byte and an empty file are each a
violation. The names that reach the host (os, open, getattr, exec, eval, compile, importlib, __import__, builtins, subprocess ...) are never referencable: a callable
passed as a VALUE (`sorted(key=os.remove)`) loads the name exactly as a call does. Exactly one function, `rio` (the root-io invoker, exempt by name), may reference
`subprocess`. Prints one `line N: reason` per violation and `nodes=<n>` last. Always exits 0; the test reads the lines.
"""
import ast
import builtins
import sys

# every node type the file may hold; anything else (With, Yield, Await, Global, Delete, Match, ...) is red
NODES = {
    "Module", "Expr", "Assign", "AugAssign", "Return", "If", "IfExp", "For", "Try", "ExceptHandler", "Raise", "Pass", "Continue", "Import", "alias",
    "FunctionDef", "ClassDef", "Lambda", "arguments", "arg", "keyword", "Call", "Name", "Attribute", "Subscript", "Slice", "Constant", "Tuple", "List", "Dict", "Set",
    "ListComp", "SetComp", "DictComp", "GeneratorExp", "comprehension", "Starred", "BoolOp", "BinOp", "UnaryOp", "Compare", "JoinedStr", "FormattedValue",
    "Load", "Store", "And", "Or", "Add", "Sub", "Mod", "BitAnd", "BitOr", "Not", "USub", "Eq", "NotEq", "Lt", "Gt", "In", "NotIn", "Is", "IsNot",
}
# modules the file may import, each once, un-aliased. A module name may only be the root of an attribute chain listed in DOTTED.
MODULES = {"argparse", "hashlib", "io", "os", "posixpath", "re", "subprocess", "sys", "time", "zipfile", "zlib"}
DOTTED = {
    "os.path.join": "pure string function", "os.path.normpath": "pure string function", "os.path.abspath": "pure string function (the script's own location)",
    "os.path.dirname": "pure string function", "os.path.basename": "pure string function", "os.umask": "the process's own umask", "os.geteuid": "who runs",
    "posixpath.normpath": "pure", "posixpath.dirname": "pure", "posixpath.basename": "pure", "hashlib.sha256": "pure hash",
    "zipfile.ZipFile": "reader of an in-memory archive: one io.BytesIO(...) argument, no mode (checked)", "zipfile.BadZipFile": "exception class",
    "zlib.error": "exception class", "io.BytesIO": "in-memory buffer", "re.compile": "pure regex constructor", "argparse.ArgumentParser": "argument parsing",
    "argparse.ArgumentTypeError": "exception class", "sys.argv": "arguments", "sys.stderr": "a stream the file prints to", "sys.exit": "leave", "sys.stdout": "a stream the file prints to (--help)",
    "time.time": "the clock, read", "time.sleep": "wait (the ready poll of temperd): no effect on the host",
    "subprocess.run": "ONLY in rio, to start root-io",
}
# builtins loaded as a CALLEE only (never as a value: `sorted(key=len)` would pass them on); exception classes may be loaded anywhere
CALLABLE_BUILTINS = {"int", "len", "range", "set", "sorted", "list", "str", "all", "print"}
EXCEPTIONS = {"Exception", "OSError", "ValueError", "SystemExit", "UnicodeDecodeError", "NotImplementedError", "RuntimeError", "EOFError"}
# methods on a value, loaded as a CALLEE only: pure readers of str, bytes, dict, list, match objects, ZipInfo, argparse, and Ctx.tool
METHODS = {"decode", "encode", "splitlines", "split", "join", "startswith", "endswith", "rstrip", "strip", "isdigit", "group", "match", "get", "items", "keys", "append",
           "is_dir", "infolist", "read", "hexdigest", "add_argument", "parse_args", "tool", "replace", "fullmatch", "groups"}
# data attributes: the context, argparse's namespace, CompletedProcess, ZipInfo, SystemExit
DATA_ATTRS = {"args", "root", "tools", "seam", "trusted_uid", "rio_opts", "acting", "changing", "zip", "sha256", "tip", "src", "subcommand", "live", "seam_anchor",
              "seam_uid", "returncode", "stdout", "stderr", "code", "filename",
              "pg", "gen", "figs", "was_active", "pg_image", "java_home", "ready_timeout", "health_url", "host", "hostkey", "address"}  # temperd's plan-to-act data and its arguments
SELF_ATTRS = {"args", "root", "tools", "seam", "trusted_uid", "rio_opts", "acting", "changing"}  # `self.X = ..` inside class Ctx only
OWN_STORES = {("ctx", "acting"), ("args", "subcommand"), ("ctx", "pg"), ("ctx", "gen"), ("ctx", "figs"), ("ctx", "was_active")}  # main() and the temperd steps set these data attributes
CLASSES = {"Ctx": (), "Refuse": ("Exception",), "Failed": ("Exception",)}
RIO_SUBCOMMANDS = {"read", "write", "mkdir", "install-from-commit", "show-from-commit", "install-archive", "symlink", "host-exec"}  # never host-read: it takes any argv
RIO_KEYWORDS = {"env", "input", "capture_output", "check"}
SPECIAL_NAMES = {"__name__", "__file__", "__doc__"}
WRITING_TOOLS = {"tee", "cp", "mv", "dd", "install", "chmod", "chown", "ln", "rm"}  # REAL_TOOLS holds none of these


def chain(node):
    """(root Name id, [attrs]) of a.b.c, or None when the root is not a Name."""
    parts = []
    while isinstance(node, ast.Attribute):
        parts.append(node.attr)
        node = node.value
    return (node.id, parts[::-1]) if isinstance(node, ast.Name) else None


class Scan:
    def __init__(self, tree):
        self.tree = tree
        self.out = []
        self.nodes = 0
        self.imported = []
        self.module_bound = {}  # module-level name -> first line
        self.bound = set()  # every name the file binds anywhere: a load of any other name is a builtin or an import, and must be on an allowlist
        for n in ast.walk(tree):
            if isinstance(n, ast.Name) and isinstance(n.ctx, ast.Store):
                self.bound.add(n.id)
            elif isinstance(n, (ast.FunctionDef, ast.ClassDef)):
                self.bound.add(n.name)
            elif isinstance(n, ast.arg):
                self.bound.add(n.arg)

    def red(self, node, why):
        self.out.append((getattr(node, "lineno", 0), why))

    def run(self):
        for n in self.tree.body:  # a module-level name is bound once: a second binding of rio, check, REAL_TOOLS ... is a rebind
            for name in self.module_names(n):
                if name in self.module_bound:
                    self.red(n, "module-level name %s is bound twice" % name)
                self.module_bound[name] = n.lineno
        self.visit(self.tree, ())
        self.real_tools()
        self.rio_pinned()

    @staticmethod
    def module_names(n):
        if isinstance(n, (ast.FunctionDef, ast.ClassDef)):
            return [n.name]
        if isinstance(n, ast.Assign):
            return [t.id for t in n.targets if isinstance(t, ast.Name)]
        return []

    def visit(self, node, stack):
        self.nodes += 1
        kind = type(node).__name__
        if kind not in NODES:
            self.red(node, "node type %s is not allowed" % kind)
            return
        handler = getattr(self, "on_" + kind, None)
        if handler is not None and handler(node, stack) is False:
            return
        inner = stack + (node,) if isinstance(node, (ast.FunctionDef, ast.Lambda, ast.ClassDef)) else stack
        for child in ast.iter_child_nodes(node):
            self.visit(child, inner)

    @staticmethod
    def in_rio(stack):
        return len(stack) == 1 and isinstance(stack[0], ast.FunctionDef) and stack[0].name == "rio"

    @staticmethod
    def reserved(name):
        return name in MODULES or name in SPECIAL_NAMES or name in dir(builtins) or name.startswith("__")  # no binding may shadow a builtin, a module or a dunder

    # ---- statements ----

    def on_Import(self, node, stack):
        if stack:
            self.red(node, "import inside a function or class")
        for a in node.names:
            if a.name not in MODULES or a.asname:
                self.red(node, "import %s%s is not one of %s, un-aliased" % (a.name, " as " + a.asname if a.asname else "", sorted(MODULES)))
            elif a.name in self.imported:
                self.red(node, "import %s twice" % a.name)
            else:
                self.imported.append(a.name)

    def on_FunctionDef(self, node, stack):
        if node.decorator_list:
            self.red(node, "decorator on %s (a decorator calls its target)" % node.name)
        init = node.name == "__init__" and stack and isinstance(stack[-1], ast.ClassDef) and stack[-1].name == "Ctx"
        if self.reserved(node.name) and not init:
            self.red(node, "def %s rebinds an allowlisted name" % node.name)
        if stack and isinstance(stack[-1], ast.ClassDef) and node.name not in ("__init__", "tool"):
            self.red(node, "method %s: a class holds __init__ and tool only (no Ctx.run: every host process is root-io's)" % node.name)
        if stack and node.name in self.module_bound and not isinstance(stack[-1], ast.ClassDef):
            self.red(node, "def %s rebinds a module-level name" % node.name)

    def on_ClassDef(self, node, stack):
        bases = tuple(b.id if isinstance(b, ast.Name) else "?" for b in node.bases)
        if stack or node.name not in CLASSES or bases != CLASSES[node.name] or node.keywords or node.decorator_list:
            self.red(node, "class %s is not one of %s, at module level" % (node.name, sorted(CLASSES)))

    def on_arg(self, node, stack):
        if self.reserved(node.arg):
            self.red(node, "parameter %s rebinds an allowlisted name" % node.arg)

    # ---- the loads: every Name and Attribute ----

    def on_Name(self, node, stack):
        n = node.id
        if isinstance(node.ctx, (ast.Store, ast.Del)):
            if self.reserved(n):
                self.red(node, "assignment rebinds %s" % n)
            return
        if n in SPECIAL_NAMES or n in EXCEPTIONS:
            return
        if n in MODULES:
            self.red(node, "name %s is not referencable (only a listed dotted use of it is)" % n)
        elif n in CALLABLE_BUILTINS:
            if not getattr(node, "callee", False):
                self.red(node, "builtin %s as a value" % n)
        elif n not in self.bound:
            self.red(node, "name %s is not bound in the file and is not on the allowlist" % n)

    def on_Attribute(self, node, stack):
        if isinstance(node.ctx, (ast.Store, ast.Del)):
            ok = (isinstance(node.value, ast.Name) and node.value.id == "self" and node.attr in SELF_ATTRS and len(stack) >= 2
                  and isinstance(stack[-1], ast.FunctionDef) and isinstance(stack[-2], ast.ClassDef) and stack[-2].name == "Ctx")
            ok = ok or (isinstance(node.value, ast.Name) and (node.value.id, node.attr) in OWN_STORES)
            if not ok:
                self.red(node, "assignment to attribute %s" % node.attr)
            return
        if node.attr.startswith("__"):
            self.red(node, "attribute %s" % node.attr)
            return
        c = chain(node)
        if c is not None and c[0] in MODULES:
            dotted = ".".join([c[0]] + c[1])
            if dotted not in DOTTED:
                self.red(node, "%s is not on the allowlist" % dotted)
            elif dotted == "subprocess.run" and not self.in_rio(stack):
                self.red(node, "subprocess is referenced outside rio")
            return False  # the whole chain is judged here; its inner attributes are not separate loads
        if node.attr in METHODS:
            if not getattr(node, "callee", False):
                self.red(node, "method %s as a value" % node.attr)
        elif node.attr not in DATA_ATTRS:
            self.red(node, "attribute %s is not on the allowlist" % node.attr)

    def on_Subscript(self, node, stack):
        if isinstance(node.ctx, (ast.Store, ast.Del)):
            v = node.value
            if not isinstance(v, ast.Name) or (v.id in self.module_bound and v.id != "SUBCOMMANDS") or self.reserved(v.id):
                self.red(node, "item assignment on %s" % (v.id if isinstance(v, ast.Name) else "an expression"))

    def on_Call(self, node, stack):
        f = node.func
        f.callee = True
        if not self.callee_ok(f):
            self.red(node, "the callee is an expression (%s), not a name, an attribute or SUBCOMMANDS[..][..]" % type(f).__name__)
        if isinstance(f, ast.Name) and f.id == "rio":
            a = node.args
            ok = (len(a) >= 2 and isinstance(a[0], ast.Name) and a[0].id == "ctx" and isinstance(a[1], ast.Constant) and a[1].value in RIO_SUBCOMMANDS)
            if not ok:
                self.red(node, "rio: the subcommand is a string literal of %s" % sorted(RIO_SUBCOMMANDS))
        if isinstance(f, ast.Attribute) and chain(f) == ("zipfile", ["ZipFile"]):
            a = node.args
            if not (len(a) == 1 and not node.keywords and isinstance(a[0], ast.Call) and chain(a[0].func) == ("io", ["BytesIO"])):
                self.red(node, "zipfile.ZipFile takes exactly one io.BytesIO(...) argument and no mode")

    def callee_ok(self, f):
        if isinstance(f, (ast.Name, ast.Attribute)):
            return True
        if isinstance(f, ast.IfExp):
            return isinstance(f.body, ast.Name) and isinstance(f.orelse, ast.Name)
        while isinstance(f, ast.Subscript):
            f = f.value
        return isinstance(f, ast.Name) and f.id == "SUBCOMMANDS"

    # ---- file-level pins ----

    def real_tools(self):
        found = False
        for n in self.tree.body:
            if isinstance(n, ast.Assign) and any(isinstance(t, ast.Name) and t.id == "REAL_TOOLS" for t in n.targets):
                found = True
                if not isinstance(n.value, ast.Dict) or not all(isinstance(k, ast.Constant) for k in n.value.keys):
                    self.red(n, "REAL_TOOLS is not a literal dict")
                    continue
                for k in sorted({k.value for k in n.value.keys} & WRITING_TOOLS):
                    self.red(n, "REAL_TOOLS holds the writing tool %s" % k)
        if not found:
            self.red(self.tree, "REAL_TOOLS not found")

    def rio_pinned(self):
        """rio is the one function that starts a process: exactly `return subprocess.run([ROOT_IO] + ..., <only env, input, capture_output, check>)`."""
        defs = [n for n in self.tree.body if isinstance(n, ast.FunctionDef) and n.name == "rio"]
        if len(defs) != 1:
            self.red(self.tree, "rio is not defined exactly once at module level")
            return
        body = defs[0].body
        ok = len(body) == 1 and isinstance(body[0], ast.Return) and isinstance(body[0].value, ast.Call) and chain(body[0].value.func) == ("subprocess", ["run"])
        if ok:
            call = body[0].value
            first = call.args[0] if call.args else None
            while isinstance(first, ast.BinOp) and isinstance(first.op, ast.Add) and isinstance(first.left, ast.BinOp):
                first = first.left  # [ROOT_IO] + a + b parses as ([ROOT_IO] + a) + b
            ok = (len(call.args) == 1 and isinstance(first, ast.BinOp) and isinstance(first.op, ast.Add) and isinstance(first.left, ast.List) and len(first.left.elts) == 1
                  and isinstance(first.left.elts[0], ast.Name) and first.left.elts[0].id == "ROOT_IO" and all(k.arg in RIO_KEYWORDS for k in call.keywords))
        if not ok:
            self.red(defs[0], "rio is not one `return subprocess.run([ROOT_IO] + ...)` with only env, input, capture_output, check")
        inside = set(ast.walk(defs[0]))
        for n in ast.walk(self.tree):
            if isinstance(n, ast.Name) and n.id == "subprocess" and n not in inside:
                self.red(n, "subprocess is referenced outside rio")


def scan_bytes(data):
    if not data.strip():
        return [(0, "the file is empty")], 0
    try:
        text = data.decode("utf-8")
    except UnicodeDecodeError as e:
        return [(0, "not UTF-8: %s" % e)], 0
    try:
        tree = ast.parse(text)
    except (SyntaxError, ValueError, RecursionError, MemoryError) as e:
        return [(0, "not parseable: %s" % e)], 0
    s = Scan(tree)
    s.run()
    return s.out, s.nodes


def main():
    try:
        with open(sys.argv[1], "rb") as f:
            out, nodes = scan_bytes(f.read())
    except BaseException as e:  # fail closed: a scanner that crashed saw nothing
        out, nodes = [(0, "scanner error: %r" % (e,))], 0
    for line, why in sorted(set(out)):
        print("line %d: %s" % (line, why))
    print("nodes=%d" % nodes)


main()
