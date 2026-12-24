package org.pragmatica.temper.v2.agent.adapter;

import java.util.List;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.seam.HostDirectory;
import org.pragmatica.temper.v2.agent.seam.HostError.Absent;
import org.pragmatica.temper.v2.agent.seam.HostText;
import org.pragmatica.temper.v2.protocol.check.Components;
import org.pragmatica.temper.v2.protocol.poll.PollBody;
import org.pragmatica.temper.v2.protocol.spec.Spec;

import static org.pragmatica.lang.Result.success;


/// The repositories this host can prepare a job of (#565): each real directory `<root>/<owner>/<name>.git`, less the mirrors `care` found
/// damaged. Listed at every poll, so a mirror that is added or removed is said at the next one. A directory that is not there holds none; one that
/// cannot be read is a failure, never an empty list: the controller refuses a submit for a repository that no host names.
/// A mirror that is a symbolic link is not listed (`HostDirectory` lists real directories). At most `PollBody.MAX_MIRRORS`, the first by name: the controller refuses a longer list whole.
public record HostMirrors(HostDirectory directories, String root, MirrorCare care) {
    private static final String SUFFIX = ".git";

    public HostMirrors(HostDirectory directories, String root, MirrorCare care) {
        this.directories = directories;
        this.root = root;
        this.care = care;
        Components.nonNull(this);
    }

    public static HostMirrors hostMirrors(HostDirectory directories, String root, MirrorCare care) {
        return new HostMirrors(directories, root, care);
    }

    public Result<List<String>> usable() {
        return under(root).flatMap(owners -> Result.allOf(owners.stream().map(this::ownedBy).toList()))
                    .map(this::offered);
    }

    private Result<List<String>> ownedBy(String owner) {
        return under(root + "/" + owner).map(names -> names.stream()
                                                           .flatMap(name -> HostText.between(name, "", SUFFIX).stream())
                                                           .map(name -> owner + "/" + name)
                                                           .toList());
    }

    private List<String> offered(List<List<String>> held) {
        return held.stream()
                   .flatMap(List::stream)
                   .filter(Spec::isRepository)
                   .filter(care::usable)
                   .sorted()
                   .limit(PollBody.MAX_MIRRORS)
                   .toList();
    }

    private Result<List<String>> under(String path) {
        return directories.subdirectories(path)
                          .fold(HostMirrors::noneWhenAbsent, Result::success);
    }

    private static Result<List<String>> noneWhenAbsent(Cause cause) {
        return cause instanceof Absent
               ? success(List.of())
               : cause.result();
    }
}
