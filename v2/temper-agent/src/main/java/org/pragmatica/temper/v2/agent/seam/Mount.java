package org.pragmatica.temper.v2.agent.seam;

import java.util.List;

import org.pragmatica.temper.v2.protocol.check.Components;


/// One mount of `/proc/self/mountinfo`, as `HostText` reads it: the filesystem type and the super-options of its superblock.
record Mount(String type, List<String> options) {
    Mount(String type, List<String> options) {
        this.type = type;
        this.options = List.copyOf(options);
        Components.nonNull(this);
    }

    static Mount mount(String type, List<String> options) {
        return new Mount(type, options);
    }
}
