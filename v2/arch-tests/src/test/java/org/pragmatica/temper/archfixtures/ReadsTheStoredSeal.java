package org.pragmatica.temper.archfixtures;

import org.pragmatica.temper.v2.protocol.verdict.StoredSeal;
import org.pragmatica.temper.v2.protocol.verdict.Verdict;

/// Control (C-445-1): a read that takes the verdict from the seal stored with the ticket.
public final class ReadsTheStoredSeal {
    public Verdict read(StoredSeal seal) {
        return seal.verdict().verdict();
    }
}
