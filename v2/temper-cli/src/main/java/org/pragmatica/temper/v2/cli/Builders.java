package org.pragmatica.temper.v2.cli;

import org.pragmatica.lang.Result;


/// What the verbs of a builder need of the controller: its address and certificate, which a new builder is told, and two acts of the admin key.
/// The adapter asks the controller (`adapter.ControllerClient`); `NONE` refuses.
public interface Builders {
    Builders NONE = new Unwired();
    /// What a new builder is told of the controller: its https address and the SHA-256 of the certificate it must find there, with a space between. Refused when
    /// the address is one only this machine reaches.
    Result<String> address();
    /// `POST /api/v1/hosts/{h}/enrol-code`: the code, which the controller shows this one time.
    Result<String> enrolCode(String builder, String cause);
    /// `POST /api/v1/hosts/{h}/undrain`: from now on the builder is given jobs.
    Result<String> undrain(String builder, String cause);

    record Unwired() implements Builders {
        @Override
        public Result<String> address() {
            return Refusal.usage("builder: no controller is reached here").result();
        }

        @Override
        public Result<String> enrolCode(String builder, String cause) {
            return Refusal.usage("builder: no controller is reached here").result();
        }

        @Override
        public Result<String> undrain(String builder, String cause) {
            return Refusal.usage("builder: no controller is reached here").result();
        }
    }
}
