package org.pragmatica.temper.v2.cli;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;


/// The controller routes the plain verbs read or act on, one method per route; an answer is the controller's JSON body as served
/// and a failure is a `ReadFailure`. The paths and their encoding live in the adapter that implements this.
public interface Wire {
    Result<String> show(String ticketId);
    Result<String> queue(Option<String> host);
    Result<String> lane(String lane);
    Result<String> hosts();
    Result<String> alarmsServed();
    Result<String> log(String ticketId);
    Result<String> cancel(String ticketId, String lane);
}
