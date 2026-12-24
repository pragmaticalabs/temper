package org.pragmatica.temper.v2.agent.adapter;

import java.util.List;
import java.util.stream.Stream;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.seam.HostDirectory;
import org.pragmatica.temper.v2.agent.seam.HostError.Absent;
import org.pragmatica.temper.v2.agent.seam.HostText;
import org.pragmatica.temper.v2.protocol.check.Components;
import org.pragmatica.temper.v2.protocol.poll.PollBody;
import org.pragmatica.temper.v2.protocol.spec.Spec;

import static org.pragmatica.lang.Option.option;
import static org.pragmatica.lang.Result.success;


/// The repositories this host can prepare a job of (#565): each real directory `<root>/<owner>/<name>.git`, less the mirrors `care` found
/// damaged. Listed at every poll, so a mirror that is added or removed is said at the next one. A directory that is not there holds none; one that
/// cannot be read is a failure, never an empty list: the controller refuses a submit for a repository that no host names.
/// A mirror that is a symbolic link is not listed (`HostDirectory` lists real directories). At most `PollBody.MAX_MIRRORS`, the first by name.
/// The controller refuses a poll whole for one name that is no repository or for a longer list, so neither is sent: a stray directory would silence the host.
/// What was left out is said as a local alarm of the same poll, and goes with its cause (C-T565-AGENT).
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

    /// What one listing found: the `names` the poll sends and one alarm text for each reason a directory was left out for (none while nothing was).
    public record Listing(List<String> names, List<String> leftOut) {
        public Listing(List<String> names, List<String> leftOut) {
            this.names = List.copyOf(names);
            this.leftOut = List.copyOf(leftOut);
        }

        static Listing listing(List<String> names, List<String> leftOut) {
            return new Listing(names, leftOut);
        }
    }

    public Result<Listing> listing() {
        return under(root).flatMap(owners -> Result.allOf(owners.stream().map(this::ownedBy).toList()))
                    .map(this::sorted);
    }

    private Result<List<String>> ownedBy(String owner) {
        return under(root + "/" + owner).map(names -> names.stream()
                                                           .map(name -> owner + "/" + name)
                                                           .toList());
    }

    private Listing sorted(List<List<String>> held) {
        var directories = held.stream().flatMap(List::stream).sorted().toList();
        var usable = directories.stream()
                                .flatMap(path -> repository(path).stream())
                                .filter(care::usable)
                                .sorted()
                                .toList();
        var stray = directories.stream().filter(path -> repository(path).isEmpty()).toList();

        return Listing.listing(usable.stream().limit(PollBody.MAX_MIRRORS).toList(),
                               Stream.of(leftOut("no <owner>/<name>.git", stray),
                                         leftOut("more than " + PollBody.MAX_MIRRORS,
                                                 usable.stream().skip(PollBody.MAX_MIRRORS).toList()))
                                     .flatMap(Option::stream)
                                     .toList());
    }

    private static Option<String> repository(String path) {
        return HostText.between(path, "", SUFFIX).filter(Spec::isRepository);
    }

    /// The count stands before the names: the alarm is cut at the width the controller takes.
    private static Option<String> leftOut(String why, List<String> names) {
        return option(names).filter(left -> !left.isEmpty())
                     .map(left -> "mirrors left out of the poll, " + why
                                 + ": " + left.size()
                                 + ": " + String.join(", ", left));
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
