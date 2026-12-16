package org.pragmatica.temper.v2.agent.unit;

import java.util.List;

import org.pragmatica.temper.v2.protocol.check.Components;


/// An image the agent keeps on the host for the container ITs and the docker probe (#414, C-414-2), named by its tag and pinned by the digest of its manifest list.
/// MARKED GUESSES: the digests were read from the Docker Hub registry on 2026-12-16 (`Docker-Content-Digest` of the tag's manifest; a tag moves, the digest does not), and the agent
/// tags the pulled digest with its tag so a Testcontainers IT, which names the tag, finds the image without the network.
public record PinnedImage(String repository, String tag, String digest) {
    /// `postgres:16-alpine`: the image every temperd IT starts; the probe runs it (`--entrypoint true`).
    public static final PinnedImage POSTGRES = new PinnedImage("postgres",
                                                               "16-alpine",
                                                               "sha256:32d89e53fae4fdd5b1dfc4d5b3bab30ddc63bc11828467ac89f80e4fcb9ae585");

    /// `testcontainers/ryuk:0.12.0`: the reaper Testcontainers 1.21.4 (temperd's version) starts before any container; read from its jar. Present-only: it has no shell, the probe never runs it.
    public static final PinnedImage RYUK = new PinnedImage("testcontainers/ryuk",
                                                           "0.12.0",
                                                           "sha256:dd3f023a6ed7015b3f95a49ccd65a2daf0c56e681422c12952b19a810dfa6298");

    /// Both images must be on the host for the probe to pass.
    public static final List<PinnedImage> REQUIRED = List.of(POSTGRES, RYUK);

    public PinnedImage(String repository, String tag, String digest) {
        this.repository = repository;
        this.tag = tag;
        this.digest = digest;
        Components.nonNull(this);
    }

    public static PinnedImage pinnedImage(String repository, String tag, String digest) {
        return new PinnedImage(repository, tag, digest);
    }

    /// `repository@sha256:...`: the reference the probe and the pull use.
    public String reference() {
        return repository + "@" + digest;
    }

    /// `repository:tag`: the name the ITs use.
    public String tagged() {
        return repository + ":" + tag;
    }
}
