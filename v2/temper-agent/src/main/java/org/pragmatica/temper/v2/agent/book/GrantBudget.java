package org.pragmatica.temper.v2.agent.book;

/// The one field of `grant.json` the book reads: the budget `b` (D761: `b(accept.json or grant.json)`). The rest of the file
/// (epoch, `answer_seq`, the window baseline) is WP5's and WP2's; unknown fields are ignored on read (`BookStores`). MARKED GUESS
/// (G-b): WP5's layout must carry `b` under this name.
public record GrantBudget(long b) {
    public static GrantBudget grantBudget(long b) {
        return new GrantBudget(b);
    }
}
