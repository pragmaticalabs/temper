package org.pragmatica.temper.v2.cli;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;


/// The controller routes the plain verbs read or act on, one method per route; an answer is the controller's JSON body as served
/// and a failure is a `ReadFailure`. The paths and their encoding live in the adapter that implements this.
public interface Wire {
    Result<String> show(String ticketId);
    Result<String> queue(Option<String> host, Option<String> state, Option<String> since);
    Result<String> lane(String lane);
    Result<String> hosts();
    Result<String> alarmsServed();
    Result<String> log(String ticketId);
    /// `GET /api/v1/tickets/{id}/reports` (#583): the `reports.xml` of the ticket's archive, the failing reports first.
    Result<String> reports(String ticketId);
    Result<String> cancel(String ticketId, String lane);
    /// `POST /api/v1/admin/booking/{mode}` (#576): the key must hold the admin role.
    Result<String> booking(String mode, String cause);
    /// `POST /api/v1/hosts/{h}/overbook` (O-1224): `percent` is a number with its `jobs`, or `off` without; the key must hold the admin role.
    Result<String> overbook(String host, String percent, Option<String> jobs, String cause);
    /// `POST /api/v1/hosts/{h}/small-slot` (temper#624): `set` is `on` or `off`; the key must hold the admin role.
    Result<String> smallSlot(String host, String set, String cause);
    /// `POST /api/v1/hosts/{h}/memory-limit`: `gib` is a number or `off`; the key must hold the admin role.
    Result<String> memoryLimit(String host, String gib, String cause);
    /// `GET /api/v1/repos`: the repositories a build may name.
    Result<String> repos();
    /// `POST /api/v1/admin/repos/add`; the key must hold the admin role.
    Result<String> addRepo(String name, String url, String cause);
    /// `POST /api/v1/admin/repos/remove`; the key must hold the admin role.
    Result<String> removeRepo(String name, String cause);
    /// `POST /api/v1/sources`: stores the bundle's bytes and answers the sha256 the controller names them by.
    Result<String> upload(byte[] bundle);
    /// `POST /api/v1/tickets`: the submit body (JSON) in, the controller's answer (JSON) out.
    Result<String> submit(String body);
}
