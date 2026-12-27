package org.pragmatica.temper.v2.temperd.agents;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.temperd.rows.Sha256;
import org.pragmatica.temper.v2.temperd.rows.VerifiedRecord.ArchiveRef;


/// The checks of the one ingest transaction (delta-log-laneclose 1.1), each one function so each can fail alone. The precondition is a
/// `tickets.sealed_hash` that is not NULL; the four checks are: sha256(raw) = H ([#statedHash]); sha256(archive) = `archive.sha256`
/// ([#archiveHash]); the archive parses as an uncompressed tar ([#tarParses]); the `log` member is there and at most 2 MiB
/// ([#logBound]). A failure is the reason of the refusal (`409`, the alarm `upload-refused(<id>)`): nothing is stored, nothing is acked,
/// and the agent keeps its buffer. The record's own `archive` field is required (an upload without one cannot be checked).
sealed interface IngestChecks {
    /// delta-log-laneclose 1.1: the `log` bound.
    long LOG_LIMIT = 2L<< 20;
    String LOG = "log";
    Cause NOT_STATED = Causes.cause("No sealed statement of this record from this epoch: the record is refused");
    Cause NOT_THE_SEALED = Causes.cause("The record is not the sealed one: its hash is not the stated hash");
    Cause ARCHIVE_UNNAMED = Causes.cause("The record names no archive (no archive field): the record is refused");
    Cause ARCHIVE_MISSING = Causes.cause("The upload carries no archive: the record is refused");

    Cause ARCHIVE_CHANGED = Causes.cause("The archive is not the sealed one: its hash is not the record's archive.sha256");

    Cause ARCHIVE_NOT_TAR = Causes.cause("The archive is not a canonical uncompressed tar (unreadable, or a member name twice): the record is refused");

    Cause LOG_MISSING = Causes.cause("The archive has no log member: the record is refused");
    Cause LOG_OVERSIZE = Causes.cause("The log member is over 2 MiB: the record is refused");

    /// What the checks after the first work on: the archive field of the record and the archive bytes sent.
    record Candidate(ArchiveRef ref, byte[] bytes) {
        static Candidate candidate(ArchiveRef ref, byte[] bytes) {
            return new Candidate(ref, bytes);
        }
    }

    /// The precondition (a stated hash) and check 1: sha256(raw) = H. `hash` is the SHA-256 of the record bytes as they came.
    static Result<Unit> statedHash(String hash, Option<String> sealedHash) {
        return sealedHash.fold(() -> NOT_STATED.<Unit> result(),
                               sealed -> hash.equals(sealed)
                                         ? Result.success(Unit.unit())
                                         : NOT_THE_SEALED.<Unit> result());
    }

    /// The record's `archive` field and the archive bytes the upload carries, both required.
    static Result<Candidate> candidate(String recordText, Option<byte[]> archive) {
        return ArchiveRef.in(recordText)
                         .flatMap(ref -> ref.toResult(ARCHIVE_UNNAMED))
                         .flatMap(ref -> archive.toResult(ARCHIVE_MISSING)
                                                .map(bytes -> Candidate.candidate(ref, bytes)));
    }

    /// Check 2: sha256(archive) = `archive.sha256`.
    static Result<Candidate> archiveHash(Candidate candidate) {
        return Sha256.hex(candidate.bytes()).flatMap(actual -> actual.equals(candidate.ref().sha256())
                                                               ? Result.success(candidate)
                                                               : ARCHIVE_CHANGED.<Candidate> result());
    }

    /// Check 3: the archive parses as an uncompressed tar that names no member twice ([Tar] is the enforcer).
    static Result<Tar> tarParses(Candidate candidate) {
        return Tar.parsed(candidate.bytes()).mapError(_ -> ARCHIVE_NOT_TAR);
    }

    /// Check 4: the `log` member is there and at most 2 MiB.
    static Result<Unit> logBound(Tar tar) {
        return Option.option(tar.members().get(LOG))
                     .toResult(LOG_MISSING)
                     .flatMap(log -> log.length <= LOG_LIMIT
                                     ? Result.success(Unit.unit())
                                     : LOG_OVERSIZE.<Unit> result());
    }

    /// The archive checks, in order: 2, 3, 4. The checked archive is what ingest stores.
    static Result<Candidate> archive(String recordText, Option<byte[]> archive) {
        return candidate(recordText, archive).flatMap(IngestChecks::archiveHash)
                        .flatMap(IngestChecks::formed);
    }

    private static Result<Candidate> formed(Candidate candidate) {
        return tarParses(candidate).flatMap(IngestChecks::logBound)
                        .map(_ -> candidate);
    }

    record unused() implements IngestChecks {}
}
