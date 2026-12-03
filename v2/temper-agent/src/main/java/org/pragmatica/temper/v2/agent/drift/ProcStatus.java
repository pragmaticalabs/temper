package org.pragmatica.temper.v2.agent.drift;

import java.util.Arrays;
import java.util.List;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.seam.HostError;
import org.pragmatica.temper.v2.agent.seam.HostFiles;
import org.pragmatica.temper.v2.agent.seam.HostText;
import org.pragmatica.temper.v2.protocol.check.Components;


/// A process's `/proc/<pid>/status`, read for the real uid and the supplementary groups (the live set of IP's D1).
record ProcStatus(long uid, List<Long> groups) {
    ProcStatus(long uid, List<Long> groups) {
        groups = List.copyOf(groups);
        this.uid = uid;
        this.groups = groups;
        Components.nonNull(this);
    }

    static ProcStatus procStatus(long uid, List<Long> groups) {
        return new ProcStatus(uid, groups);
    }

    static Result<ProcStatus> procStatus(HostFiles files, String path) {
        return files.read(path)
                    .flatMap(text -> procStatus(path, text));
    }

    boolean holds(long gid) {
        return groups.contains(gid);
    }

    private static Result<ProcStatus> procStatus(String path, String text) {
        return Result.all(row(path, text, "Uid:").flatMap(tokens -> uid(path, tokens)),
                          row(path, text, "Groups:").flatMap(tokens -> groups(path, tokens)))
                     .map((uid, groups) -> procStatus(uid, groups));
    }

    private static Result<List<String>> row(String path, String text, String key) {
        return Option.from(text.lines().filter(line -> line.startsWith(key)).findFirst())
                     .toResult(HostError.Malformed.malformed(path, "no " + key + " row"))
                     .map(line -> tokens(line.substring(key.length())));
    }

    private static List<String> tokens(String text) {
        return Arrays.stream(text.trim().split("\\s+"))
                     .filter(token -> !token.isEmpty())
                     .toList();
    }

    private static Result<Long> uid(String path, List<String> tokens) {
        return Option.from(tokens.stream().findFirst())
                     .toResult(HostError.Malformed.malformed(path, "empty Uid: row"))
                     .flatMap(token -> HostText.number(path + " Uid", token));
    }

    private static Result<List<Long>> groups(String path, List<String> tokens) {
        return Result.allOf(tokens.stream().map(token -> HostText.number(path + " Groups", token)).toList());
    }
}
