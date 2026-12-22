package org.pragmatica.temper.v2.agent.source;

import org.pragmatica.lang.Cause;
import org.pragmatica.temper.v2.protocol.check.Components;


/// Why a job's source cannot become its workspace (D:1126-1129, TK3): the job does not start. Each cause names a reason, the
/// spelling the job start puts in `refused[{id, reason}]`; the text says what was found. The invariant these enforce: the workspace
/// a job sees holds exactly the tree of the submitted `HEAD`, or the ticket is refused before it runs.
public sealed interface SourceError extends Cause {
    String reason();

    /// The bytes delivered are above the 64 MiB cap of a source bundle.
    record TooLarge(long size, String message) implements SourceError {
        public static final long LIMIT = 64L<< 20;

        public TooLarge(long size, String message) {
            this.size = size;
            this.message = message;
            Components.nonNull(this);
        }

        public static TooLarge tooLarge(long size) {
            return new TooLarge(size, "The source bundle is " + size + " bytes, above the 64 MiB cap");
        }

        @Override
        public String reason() {
            return "bundle-too-large";
        }
    }

    /// The bytes do not hash to the name the offer gave them: the blob is not the one the ticket was submitted with.
    record HashMismatch(String expected, String found, String message) implements SourceError {
        public HashMismatch(String expected, String found, String message) {
            this.expected = expected;
            this.found = found;
            this.message = message;
            Components.nonNull(this);
        }

        public static HashMismatch hashMismatch(String expected, String found) {
            return new HashMismatch(expected,
                                    found,
                                    "The source bundle hashes to " + found + ", the offer names " + expected);
        }

        @Override
        public String reason() {
            return "bundle-hash-mismatch";
        }
    }

    /// The controller does not hold the bundle, or could not be asked for it.
    record NotFetched(String sha256, String message) implements SourceError {
        public NotFetched(String sha256, String message) {
            this.sha256 = sha256;
            this.message = message;
            Components.nonNull(this);
        }

        public static NotFetched notFetched(String sha256, String detail) {
            return new NotFetched(sha256, "The source bundle " + sha256 + " could not be fetched: " + detail);
        }

        @Override
        public String reason() {
            return "bundle-not-fetched";
        }
    }

    /// `git bundle verify` refuses the bundle: it is damaged or is not a bundle.
    record Unverifiable(String detail, String message) implements SourceError {
        public Unverifiable(String detail, String message) {
            this.detail = detail;
            this.message = message;
            Components.nonNull(this);
        }

        public static Unverifiable unverifiable(String detail) {
            return new Unverifiable(detail, "git bundle verify refuses the source bundle: " + detail);
        }

        @Override
        public String reason() {
            return "bundle-unverifiable";
        }
    }

    /// The bundle's base is not in the host's mirror: the bundle cannot be applied here.
    record BaseMissing(String detail, String message) implements SourceError {
        public BaseMissing(String detail, String message) {
            this.detail = detail;
            this.message = message;
            Components.nonNull(this);
        }

        public static BaseMissing baseMissing(String detail) {
            return new BaseMissing(detail, "The host's mirror lacks the base of the source bundle: " + detail);
        }

        @Override
        public String reason() {
            return "base-missing";
        }
    }

    /// The sha the submit named is not 40 lowercase hex characters, so it is refused before it reaches any git argument vector.
    record BadHead(String sha, String message) implements SourceError {
        public BadHead(String sha, String message) {
            this.sha = sha;
            this.message = message;
            Components.nonNull(this);
        }

        public static BadHead badHead(String sha) {
            return new BadHead(sha, "The sha the submit named is not 40 lowercase hex characters: " + sha);
        }

        @Override
        public String reason() {
            return "head-invalid";
        }
    }

    /// The bundle ends on another commit than the one the submit named.
    record HeadMismatch(String expected, String found, String message) implements SourceError {
        public HeadMismatch(String expected, String found, String message) {
            this.expected = expected;
            this.found = found;
            this.message = message;
            Components.nonNull(this);
        }

        public static HeadMismatch headMismatch(String expected, String found) {
            return new HeadMismatch(expected,
                                    found,
                                    "The source bundle ends on " + found + ", the submit named " + expected);
        }

        @Override
        public String reason() {
            return "head-mismatch";
        }
    }

    /// The workspace, once made, is not the submitted `HEAD` with a clean tree (VR6).
    record WorkspaceWrong(String detail, String message) implements SourceError {
        public WorkspaceWrong(String detail, String message) {
            this.detail = detail;
            this.message = message;
            Components.nonNull(this);
        }

        public static WorkspaceWrong workspaceWrong(String detail) {
            return new WorkspaceWrong(detail, "The workspace is not the submitted tree: " + detail);
        }

        @Override
        public String reason() {
            return "workspace-wrong";
        }
    }

    /// #550: the path a `script` ticket names is not a regular file in the tree of the submitted sha; `origin` is what the commit holds there (`ScriptFile.Unusable`), whose name and path the message repeats, so the submitter reads them in the record.
    record ScriptUnusable(Cause origin, String message) implements SourceError, Cause.Wrapped {
        public ScriptUnusable(Cause origin, String message) {
            this.origin = origin;
            this.message = message;
            Components.nonNull(this);
        }

        public static ScriptUnusable scriptUnusable(Cause origin) {
            return new ScriptUnusable(origin,
                                      "The script is not a regular file of the submitted commit: " + origin.message());
        }

        @Override
        public String reason() {
            return "script-unusable";
        }
    }

    /// Git or the filesystem failed under a step: the host cannot make the workspace now.
    record NotMade(String step, String message) implements SourceError {
        public NotMade(String step, String message) {
            this.step = step;
            this.message = message;
            Components.nonNull(this);
        }

        public static NotMade notMade(String step, String detail) {
            return new NotMade(step, "The workspace could not be made at " + step + ": " + detail);
        }

        @Override
        public String reason() {
            return "workspace-not-made";
        }
    }
}
