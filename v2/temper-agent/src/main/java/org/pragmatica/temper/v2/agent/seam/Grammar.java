package org.pragmatica.temper.v2.agent.seam;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.protocol.check.Components;

import static org.pragmatica.lang.Option.option;


/// The grammar of one host text file, the one table `HostText` reads every line of that file against (C-S2-PARSE). There is no
/// per-file check beside this table, and one rule for every file (C-S2-PARSE-2):
///
/// Required keys match their declared shape exactly; an unlisted key is checked only against the file's generic line form and its
/// value is never read; a malformed line anywhere makes the whole file unreadable.
///
/// A line of a named key is read when its columns fit that key's shape exactly (a variadic shape: at least its columns); a
/// line of any other key must fit one of the generic forms, and then it is dropped, so the table holds nothing of it. A line
/// that fits no form, an unknown unit, a repeated key or a `required` key the text lacks makes the whole read fail. A kernel
/// that adds a field does not make a file unreadable, because an unlisted key is never refused for being unlisted.
///
/// - `suffix`: what the kernel writes after the key (`:` in meminfo, nothing elsewhere)
/// - `header`: the columns of each line before the first row (the two lines `arcstats` opens with), a column that is empty
///   being any text
/// - `keys`: the keys named here, each with its own shape, every `required` key among them; a file of a bare figure names its
///   one key as the grammar's `what`
/// - `generic`: the generic line forms, the shapes a line of an unnamed key may take (a table whose keys the agent does not
///   read, and that differ between kernels); only their columns are checked, never their value
/// - `required`: the keys the reader needs; a text without one was cut short
public record Grammar(String what,
                      String suffix,
                      List<List<String>> header,
                      Map<String, Shape> keys,
                      List<Shape> generic,
                      List<String> required,
                      Form form) {
    /// The unit column of a line: a count has none (its `token` is empty), `kB` is times 1024.
    public enum Unit {
        NONE("", 1),
        KILOBYTES("kB", 1024);
        private final String token;
        private final long factor;
        Unit(String token, long factor) {
            this.token = token;
            this.factor = factor;
        }
        /// The text of the unit column.
        public String token() {
            return token;
        }
        /// What a figure of this unit is multiplied by to give bytes.
        public long factor() {
            return factor;
        }
    }

    /// The columns of one line: `arity` of them, the figure in column `value`, the unit (if any) the last. `keyed` lines open
    /// with the key; a line that is not keyed is one bare figure.
    public record Shape(boolean keyed, int arity, int value, Unit unit, boolean variadic) {
        /// `key figure`: a count, or the bytes `memory.stat` writes without a unit.
        public static final Shape COUNT = shape(true, 2, 1, Unit.NONE);
        /// `key figure kB`.
        public static final Shape KILOBYTES = shape(true, 3, 1, Unit.KILOBYTES);
        /// `name type figure`: a kstat row.
        public static final Shape ROW = shape(true, 3, 2, Unit.NONE);
        /// One figure and nothing else: `memory.current`, `memory.max`, `zfs_arc_max`.
        public static final Shape NUMBER = shape(false, 1, 0, Unit.NONE);
        /// `key figure figure ...`: the key and then 0..n counts (`Groups:` of `/proc/<pid>/status`); `arity` is the least
        /// number of columns (the key), `value` the column of the first figure.
        public static final Shape VARIADIC = shape(true, 1, 1, Unit.NONE, true);

        public Shape(boolean keyed, int arity, int value, Unit unit, boolean variadic) {
            this.keyed = keyed;
            this.arity = arity;
            this.value = value;
            this.unit = unit;
            this.variadic = variadic;
            Components.nonNull(this);
        }

        public static Shape shape(boolean keyed, int arity, int value, Unit unit) {
            return shape(keyed, arity, value, unit, false);
        }

        /// A shape of `arity` columns, or at least `arity` when `variadic`: the columns from `value` on are each one figure.
        public static Shape shape(boolean keyed, int arity, int value, Unit unit, boolean variadic) {
            return new Shape(keyed, arity, value, unit, variadic);
        }
    }

    /// How a file lays its text out. `Lines` is every file above (keyed or bare lines, the rule of this record); the others are
    /// the texts that are not lines of figures (C-S2-PARSE-4, C-S2-PARSE-5, the line of words of a command's output and the opening
    /// line of a refusal), each read by the same one parser.
    public sealed interface Form {
        /// Lines of keyed or bare figures, read against `keys`, `generic` and `required`.
        Form LINES = new Lines();

        /// One line of text: `lead` and then an absolute path (`0::/temper.slice/user@1001.service`, a unified cgroup of
        /// `/proc/<pid>/cgroup`). More than one line (a hybrid or v1 host), a line without `lead`, an empty path and a path that is
        /// not absolute are each unreadable.
        static Form text(String lead) {
            return new Text(lead);
        }

        /// One record of `fields`, split at `separator` (`getent` rows): exactly that many fields, each of its kind, and exactly
        /// one record in the text.
        static Form records(String separator, List<Field> fields) {
            return new Records(separator, fields);
        }

        /// One text that opens with the line `line`, whatever follows (the refusal of `git bundle verify` opens with the line that names the
        /// missing prerequisite commits and then lists them): the table holds the opening line and the commits listed. Any other
        /// opening, an empty text included, is unreadable.
        static Form opening(String line) {
            return new Opening(line);
        }

        /// One line of one or more words, each pair of them at one space (`id -Gn <user>`: the names of the groups of a user). A text
        /// that is not exactly one line, and an empty word (a leading, a trailing or a doubled space) are each unreadable.
        static Form words() {
            return new Words();
        }

        /// Lines of mounts (`/proc/self/mountinfo`): each line is `id parent major:minor root point options`, any number of optional
        /// fields, a `-`, and then the filesystem type, the source and the super-options. A line that does not fit is unreadable; a
        /// text that ends inside a line, or holds no mount, is unreadable.
        static Form mounts() {
            return new Mounts();
        }

        /// A definition file the agent packs (`ops/v2/provision/toolchain`): a line is a key and the words after it, at any whitespace; a blank line, a
        /// `#` comment and a line of the key alone hold nothing. The table holds the words of every key under it (`names`); a key written twice
        /// is held by its first line.
        static Form definition() {
            return new Definition();
        }

        /// Bare figures, one to a line, named by `names` in the order of the lines (`own-pinned.max`, the sampler's file: the max in bytes, then the seconds sampled). A text that
        /// has more or fewer lines than names, a blank line, a line that is not a non-negative number, or one that ends inside its last line is unreadable.
        static Form figures(String... names) {
            return new Figures(List.of(names));
        }

        record Lines() implements Form {}

        record Figures(List<String> names) implements Form {
            public Figures(List<String> names) {
                this.names = List.copyOf(names);
                Components.nonNull(this);
            }
        }

        record Mounts() implements Form {}

        record Opening(String line) implements Form {
            public Opening(String line) {
                this.line = line;
                Components.nonNull(this);
            }
        }

        record Words() implements Form {}

        record Definition() implements Form {}

        record Text(String lead) implements Form {
            public Text(String lead) {
                this.lead = lead;
                Components.nonNull(this);
            }
        }

        record Records(String separator, List<Field> fields) implements Form {
            public Records(String separator, List<Field> fields) {
                this.separator = separator;
                this.fields = List.copyOf(fields);
                Components.nonNull(this);
            }
        }
    }

    /// One field of a record. A field with a name is kept in the table; one with no name is checked for its kind and its value is
    /// never read (the unlisted key's rule, for a record).
    public record Field(String name, Kind kind) {
        /// What a field holds.
        public enum Kind {
            /// Any text (it holds no separator, and no line end).
            WORD,
            /// A decimal number.
            NUMBER
        }

        public Field(String name, Kind kind) {
            this.name = name;
            this.kind = kind;
            Components.nonNull(this);
        }

        public static Field field(String name, Kind kind) {
            return new Field(name, kind);
        }

        /// A word whose value is never read.
        public static final Field ANY_WORD = field("", Kind.WORD);
        /// A number that is checked and whose value is never read.
        public static final Field ANY_NUMBER = field("", Kind.NUMBER);
    }

    public Grammar(String what,
                   String suffix,
                   List<List<String>> header,
                   Map<String, Shape> keys,
                   List<Shape> generic,
                   List<String> required,
                   Form form) {
        this.what = what;
        this.suffix = suffix;
        this.header = List.copyOf(header);
        this.keys = Map.copyOf(keys);
        this.generic = List.copyOf(generic);
        this.required = List.copyOf(required);
        this.form = form;
        Components.nonNull(this);
    }

    public static Grammar grammar(String what,
                                  String suffix,
                                  List<List<String>> header,
                                  Map<String, Shape> keys,
                                  List<Shape> generic,
                                  List<String> required) {
        return new Grammar(what, suffix, header, keys, generic, required, Form.LINES);
    }

    /// A file or a command's output that is not lines of figures: one line of text or one record, by its `form`.
    public static Grammar grammar(String what, Form form) {
        return new Grammar(what, "", List.of(), Map.of(), List.of(), List.of(), form);
    }

    /// The shape the grammar declares for the key, if it names it.
    public Option<Shape> declared(String key) {
        return option(keys.get(key));
    }

    /// Each of the keys declared as a count.
    public static Map<String, Shape> counts(String... keys) {
        return Arrays.stream(keys).collect(Collectors.toMap(key -> key, _ -> Shape.COUNT));
    }

    /// `count` columns of any text.
    public static List<String> anything(int count) {
        return Collections.nCopies(count, "");
    }

    /// A file of one number and a line end: its one key is `what`, and it has no generic form (any other line is malformed).
    public static Grammar grammar(String what) {
        return grammar(what, "", List.of(), Map.of(what, Shape.NUMBER), List.of(), List.of(what));
    }

    /// `/proc/meminfo`: `Key:   123 kB` bytes, `HugePages_Total:  0` a count. The three byte figures the reserve reads are
    /// required; any other key need only be a count line or a kB line and its figure is never read (the kernel's list of keys
    /// differs between versions, so only the keys the agent reads, and the one count it pins, are named).
    public static final Grammar MEMINFO = grammar("meminfo",
                                                  ":",
                                                  List.of(),
                                                  Map.of("MemTotal",
                                                         Shape.KILOBYTES,
                                                         "MemFree",
                                                         Shape.KILOBYTES,
                                                         "KReclaimable",
                                                         Shape.KILOBYTES,
                                                         "MemAvailable",
                                                         Shape.KILOBYTES,
                                                         "HugePages_Total",
                                                         Shape.COUNT),
                                                  List.of(Shape.COUNT, Shape.KILOBYTES),
                                                  List.of("MemTotal", "MemFree", "KReclaimable"));

    /// The 1-minute figure of `LOADAVG`.
    public static final String LOAD_ONE = "one";
    /// The 15-minute figure of `LOADAVG`.
    public static final String LOAD_FIFTEEN = "fifteen";

    /// `/proc/loadavg`: the one record `0.52 0.58 0.59 2/1234 56789`; the first and the third figure, the 1-minute and the 15-minute load, are read.
    public static final Grammar LOADAVG = grammar("loadavg",
                                                  Form.records(" ",
                                                               List.of(Field.field(LOAD_ONE, Field.Kind.WORD),
                                                                       Field.ANY_WORD,
                                                                       Field.field(LOAD_FIFTEEN, Field.Kind.WORD),
                                                                       Field.ANY_WORD,
                                                                       Field.ANY_WORD)));

    /// The root cgroup's `memory.stat`: `key bytes`; the five figures the reserve charges and subtracts are required.
    public static final Grammar ROOT_MEMORY_STAT = grammar("memory.stat",
                                                           "",
                                                           List.of(),
                                                           counts("anon", "file", "kernel", "sock", "slab_reclaimable"),
                                                           List.of(Shape.COUNT),
                                                           List.of("anon", "file", "kernel", "sock", "slab_reclaimable"));

    /// A job or slice cgroup's `memory.stat`: the five figures of the pinned formula are required. `anon` (#470, the job's end reading of its anonymous memory) is named so its figure is held, and is not required: a text without it
    /// is a table whose `anon` read fails (never a zero), and the formula's reads do not need it.
    public static final Grammar CGROUP_MEMORY_STAT = grammar("memory.stat",
                                                             "",
                                                             List.of(),
                                                             counts("active_file",
                                                                    "inactive_file",
                                                                    "file_dirty",
                                                                    "file_writeback",
                                                                    "slab_reclaimable",
                                                                    "anon"),
                                                             List.of(Shape.COUNT),
                                                             List.of("active_file",
                                                                     "inactive_file",
                                                                     "file_dirty",
                                                                     "file_writeback",
                                                                     "slab_reclaimable"));

    /// The sampler's own file, `<out>/<id>/own-pinned.max` (auto-sizing S1): the max pinned bytes of the run, then the seconds the sampler read the cgroup. Not a host file: the agent
    /// writes it, and reads it back (a restart, the seal) through the same parser as every other text it reads.
    public static final Grammar OWN_PINNED_MAX = grammar("own-pinned.max", Form.figures("max_bytes", "sampled_seconds"));

    public static final Grammar MEMORY_CURRENT = grammar("memory.current");
    public static final Grammar MEMORY_MAX = grammar("memory.max");
    public static final Grammar MEMORY_PEAK = grammar("memory.peak");
    public static final Grammar ARC_MAX = grammar("zfs_arc_max");

    /// OpenZFS `arcstats`: a kstat header of seven columns, the line `name type data`, then `name type figure` rows, of which
    /// `size` is required (marked guess: the seven-column first line is the kstat header `kid type flags ndata size crtime
    /// snaptime`; `PathTableHostIT` reading a real ZFS host settles it).
    public static final Grammar ARCSTATS = grammar("arcstats",
                                                   "",
                                                   List.of(anything(7), List.of("name", "type", "data")),
                                                   Map.of("size", Shape.ROW),
                                                   List.of(Shape.ROW),
                                                   List.of("size"));

    /// `/proc/vmstat`: `key count` on every line, hundreds of keys that differ between kernels, so only `oom_kill`
    /// (the kernel's own OOM kill counter), the one the window reads, is named and required; every other line is an unlisted key
    /// (its value is never read).
    public static final Grammar VMSTAT = grammar("vmstat",
                                                 "",
                                                 List.of(),
                                                 counts("oom_kill"),
                                                 List.of(Shape.COUNT),
                                                 List.of("oom_kill"));

    /// A cgroup's `memory.events`: `key count` (`low high max oom oom_kill`, and `oom_group_kill` on newer kernels); the two
    /// counters the window reads are named and required; every other key is unlisted (its value is never read).
    public static final Grammar MEMORY_EVENTS = grammar("memory.events",
                                                        "",
                                                        List.of(),
                                                        counts("oom_kill", "oom"),
                                                        List.of(Shape.COUNT),
                                                        List.of("oom_kill", "oom"));

    /// A cgroup's `memory.events.local`: the same keys as `memory.events`, counting the cgroup itself and not its subtree.
    public static final Grammar MEMORY_EVENTS_LOCAL = grammar("memory.events.local",
                                                              "",
                                                              List.of(),
                                                              counts("oom_kill", "oom"),
                                                              List.of(Shape.COUNT),
                                                              List.of("oom_kill", "oom"));

    /// `/proc/<pid>/status` (and `/proc/self/status`): `Key:\tvalue...`. `Uid:` is required with its four ids (real, effective, saved,
    /// filesystem; the agent reads the first), `Gid:` likewise with its four ids (all four are read: `Groups:` lists only the
    /// supplementary groups, so the primary gid is the one place a docker-gid process shows) and `Groups:` with 0..n group ids (an
    /// empty `Groups:` is no group). Every other key
    /// (`Name:`, `State:`, `Cpus_allowed_list:` which holds `0-3,5`, which is not a number) is any `Key:` line, and its value is
    /// never read: `Cpus_allowed_list` stays unlisted until something reads it (C-S2-PARSE-3).
    public static final Grammar PROC_STATUS = grammar("status",
                                                      ":",
                                                      List.of(),
                                                      Map.of("Uid",
                                                             Shape.shape(true, 5, 1, Unit.NONE),
                                                             "Gid",
                                                             Shape.shape(true, 5, 1, Unit.NONE, true),
                                                             "Groups",
                                                             Shape.VARIADIC),
                                                      List.of(Shape.VARIADIC),
                                                      List.of("Uid", "Gid", "Groups"));

    public static final Grammar MIN_FREE_KBYTES = grammar("min_free_kbytes");
    public static final Grammar WATERMARK_SCALE_FACTOR = grammar("watermark_scale_factor");
    public static final Grammar OOM_GROUP = grammar("memory.oom.group");

    /// A cgroup's `cgroup.events`: `key figure`; `populated` is required (the flag the root-children check reads), any other key
    /// (`frozen`, a later kernel's) is a count line whose figure is never read.
    public static final Grammar CGROUP_EVENTS = grammar("cgroup.events",
                                                        "",
                                                        List.of(),
                                                        counts("populated"),
                                                        List.of(Shape.COUNT),
                                                        List.of("populated"));

    /// `/proc/<pid>/cgroup` of a host that is cgroup v2 only: the one line `0::<path>`, the path absolute. The kernel writes one row
    /// per hierarchy, so a hybrid or v1 host (more than one line) is unreadable, never read as its first or last row.
    public static final Grammar PROC_CGROUP = grammar("cgroup", Form.text("0::"));
    /// `id -Gn <user>`: the names of the groups of the user, the primary group among them, on one line. The agent reads the set of
    /// `temper` through it (S6), and the names are what a difference names.
    public static final Grammar GROUP_NAMES = grammar("id -Gn", Form.words());
    /// `getent passwd <name>`: `name:passwd:uid:gid:gecos:home:shell`; the numbers are checked and `uid` and `gid` are read. One row.
    /// `/proc/self/mountinfo`: one mount per line, `id parent major:minor root point options [optional fields] - fstype source
    /// super-options`. The table holds, under each filesystem type, the super-options of every mount of that type.
    public static final Grammar MOUNTINFO = grammar("mountinfo", Form.mounts());
    /// The job toolchain's definition (`ops/v2/provision/toolchain`): `root`, `maven` and `java` lines, and the command lists, each a key and words.
    public static final Grammar TOOLCHAIN = grammar("toolchain", Form.definition());

    public static final Grammar PASSWD_ROW = grammar("getent passwd",
                                                     Form.records(":",
                                                                  List.of(Field.ANY_WORD,
                                                                          Field.ANY_WORD,
                                                                          Field.field("uid", Field.Kind.NUMBER),
                                                                          Field.field("gid", Field.Kind.NUMBER),
                                                                          Field.ANY_WORD,
                                                                          Field.ANY_WORD,
                                                                          Field.ANY_WORD)));

    /// `git bundle list-heads <bundle> HEAD`: the one record `<sha> HEAD`, the sha of the bundle's `HEAD` ref read as `head`. No record
    /// (a bundle without a `HEAD`), a second record or a record of another shape is unreadable.
    public static final Grammar BUNDLE_HEAD = grammar("git bundle list-heads",
                                                      Form.records(" ",
                                                                   List.of(Field.field("head", Field.Kind.WORD),
                                                                           Field.ANY_WORD)));

    /// `git rev-parse HEAD`: the one line of the commit `HEAD` names, read as `sha`.
    public static final Grammar COMMIT_ID = grammar("git rev-parse",
                                                    Form.records(" ",
                                                                 List.of(Field.field("sha", Field.Kind.WORD))));

    /// `git status --porcelain`: a line for every changed or untracked path, so a clean tree is the text with no line, and any line is
    /// unreadable (it names a path that is not the submitted tree).
    public static final Grammar CLEAN_TREE = grammar("git status --porcelain",
                                                     "",
                                                     List.of(),
                                                     Map.of(),
                                                     List.of(),
                                                     List.of());

    /// The refusal of `git bundle verify` for a base the repository lacks (`LC_ALL=C`: the line is git's own wording, so a git whose
    /// wording differs reads as another refusal, never as this one).
    public static final Grammar PREREQUISITES_MISSING = grammar("git bundle verify",
                                                                Form.opening("error: Repository lacks these prerequisite commits:"));

    /// The grammar of an entry that is not read as text (a directory the agent lists, a program it runs): it names no key and has
    /// no generic form, so any line of text read against it is malformed.
    public static final Grammar NO_TEXT = grammar("no text", "", List.of(), Map.of(), List.of(), List.of());

    /// A cgroup's `cpu.stat`: `key count` lines (`usage_usec user_usec system_usec`, and the throttling counters when a CPU limit
    /// is set); the one counter the mutation bound reads (MU7) is named and required; every other key is unlisted.
    public static final Grammar CPU_STAT = grammar("cpu.stat",
                                                   "",
                                                   List.of(),
                                                   counts("usage_usec"),
                                                   List.of(Shape.COUNT),
                                                   List.of("usage_usec"));
}
