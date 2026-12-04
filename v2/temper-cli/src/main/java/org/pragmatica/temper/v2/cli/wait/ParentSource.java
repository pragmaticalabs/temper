package org.pragmatica.temper.v2.cli.wait;

import org.pragmatica.lang.Option;


/// The wait's parent right now; empty when the source knows of none.
public interface ParentSource {
    Option<Parent> parent();
}
