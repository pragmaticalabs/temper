package org.pragmatica.temper.v2.cli.prove;

import org.pragmatica.lang.Result;


/// The text of the file named `file` as a tree, or a refusal naming the file.
public interface XmlReader {
    Result<XmlNode> read(String file, String text);
}
