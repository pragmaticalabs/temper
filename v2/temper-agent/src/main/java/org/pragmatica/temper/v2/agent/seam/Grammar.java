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
                      List<String> required) {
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

    public Grammar(String what,
                   String suffix,
                   List<List<String>> header,
                   Map<String, Shape> keys,
                   List<Shape> generic,
                   List<String> required) {
        this.what = what;
        this.suffix = suffix;
        this.header = List.copyOf(header);
        this.keys = Map.copyOf(keys);
        this.generic = List.copyOf(generic);
        this.required = List.copyOf(required);
        Components.nonNull(this);
    }

    public static Grammar grammar(String what,
                                  String suffix,
                                  List<List<String>> header,
                                  Map<String, Shape> keys,
                                  List<Shape> generic,
                                  List<String> required) {
        return new Grammar(what, suffix, header, keys, generic, required);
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
                                                         "HugePages_Total",
                                                         Shape.COUNT),
                                                  List.of(Shape.COUNT, Shape.KILOBYTES),
                                                  List.of("MemTotal", "MemFree", "KReclaimable"));

    /// The root cgroup's `memory.stat`: `key bytes`; the five figures the reserve charges and subtracts are required.
    public static final Grammar ROOT_MEMORY_STAT = grammar("memory.stat",
                                                           "",
                                                           List.of(),
                                                           counts("anon", "file", "kernel", "sock", "slab_reclaimable"),
                                                           List.of(Shape.COUNT),
                                                           List.of("anon", "file", "kernel", "sock", "slab_reclaimable"));

    /// A job or slice cgroup's `memory.stat`: the five figures of the pinned formula are required.
    public static final Grammar CGROUP_MEMORY_STAT = grammar("memory.stat",
                                                             "",
                                                             List.of(),
                                                             counts("active_file",
                                                                    "inactive_file",
                                                                    "file_dirty",
                                                                    "file_writeback",
                                                                    "slab_reclaimable"),
                                                             List.of(Shape.COUNT),
                                                             List.of("active_file",
                                                                     "inactive_file",
                                                                     "file_dirty",
                                                                     "file_writeback",
                                                                     "slab_reclaimable"));

    public static final Grammar MEMORY_CURRENT = grammar("memory.current");
    public static final Grammar MEMORY_MAX = grammar("memory.max");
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
    /// filesystem; the agent reads the first) and `Groups:` with 0..n group ids (an empty `Groups:` is no group). Every other key
    /// (`Name:`, `State:`, `Cpus_allowed_list:` which holds `0-3,5`, which is not a number) is any `Key:` line, and its value is
    /// never read: `Cpus_allowed_list` stays unlisted until something reads it (C-S2-PARSE-3).
    public static final Grammar PROC_STATUS = grammar("status",
                                                      ":",
                                                      List.of(),
                                                      Map.of("Uid",
                                                             Shape.shape(true, 5, 1, Unit.NONE),
                                                             "Groups",
                                                             Shape.VARIADIC),
                                                      List.of(Shape.VARIADIC),
                                                      List.of("Uid", "Groups"));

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

    /// The grammar of an entry that is not read as text (a directory the agent lists, a program it runs): it names no key and has
    /// no generic form, so any line of text read against it is malformed.
    public static final Grammar NO_TEXT = grammar("no text", "", List.of(), Map.of(), List.of(), List.of());
}
