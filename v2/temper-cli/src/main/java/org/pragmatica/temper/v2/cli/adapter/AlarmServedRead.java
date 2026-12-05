package org.pragmatica.temper.v2.cli.adapter;

/// A CLI-local MIRROR of the part of temperd's `AlarmServed` the CLI reads (G1): the alarm's text, the id a push compares.
public record AlarmServedRead(String id) {}
