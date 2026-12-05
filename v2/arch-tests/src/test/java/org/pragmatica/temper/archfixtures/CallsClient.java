package org.pragmatica.temper.archfixtures;

import org.pragmatica.temper.v2.terms.TermsClient;

/// Failure input: a class outside TermsClient's package that calls it.
public final class CallsClient {
    public Object client() {
        return TermsClient.installed();
    }
}
