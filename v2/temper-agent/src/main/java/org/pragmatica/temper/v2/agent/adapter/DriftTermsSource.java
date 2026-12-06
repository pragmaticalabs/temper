package org.pragmatica.temper.v2.agent.adapter;

import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.drift.DriftTerms;


/// SEAM (drift terms): the terms the drift guard compares the host with, as they stand now. A read that fails is a poll that is not
/// sent; the terms are never defaulted.
public interface DriftTermsSource {
    Result<DriftTerms> drift();
}
