# The box of the v1-closed tests (temper v2 S0A): a throwaway Ubuntu with the programs the identity close and its reader read
# (cron for a crontab, sudo, systemd-analyze, sshd for `sshd -T`, python3 for identity-check.py). Built by V1Box on first use,
# tagged by the md5 of this file; run --pid=host with SYS_ADMIN, AUDIT_CONTROL and SYS_PTRACE only, AppArmor unconfined (the reader requires the init pid namespace, C-L3).
FROM ubuntu:24.04
ENV DEBIAN_FRONTEND=noninteractive
RUN apt-get update \
 && apt-get install -y --no-install-recommends cron sudo systemd python3 openssh-server util-linux passwd procps ca-certificates \
 && rm -rf /var/lib/apt/lists/* \
 && mkdir -p /run/sshd
