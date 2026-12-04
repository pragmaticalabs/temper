package org.pragmatica.temper.v2.agent.entry;

import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.protocol.poll.PollBody;


/// One poll on the wire: the body goes out, the controller's reply comes back. One poll is in flight at a time (IB1), so there is
/// no concurrency to express. The HTTP adapter is the production one.
public interface PollTransport {
    Result<PollReply> exchange(PollBody body);
}
