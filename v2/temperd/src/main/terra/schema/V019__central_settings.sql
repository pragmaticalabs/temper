-- V019: what a builder needs to know and must not carry itself, so that a change of it is one command and no release.
-- repos: every repository a build may name and where a builder fetches it from; each answer to a poll lists them all.
-- hosts.memory_limit: a bound of the host's H, in bytes; the lower of the two counts as its H. NULL, as in every row from before: the host's own H decides.
CREATE TABLE repos (
    name TEXT NOT NULL,
    url TEXT NOT NULL
);
-- one row per repository however its name is spelled, as the forge itself reads names.
CREATE UNIQUE INDEX repos_name ON repos (lower(name));
ALTER TABLE hosts ADD COLUMN memory_limit BIGINT;
ALTER TABLE hosts ADD CONSTRAINT hosts_memory_limit CHECK (memory_limit > 0);
