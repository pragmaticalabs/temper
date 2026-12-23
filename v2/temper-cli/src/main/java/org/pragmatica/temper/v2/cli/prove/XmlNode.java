package org.pragmatica.temper.v2.cli.prove;

import java.util.List;
import java.util.Map;
import java.util.stream.Stream;


/// A pom as a value: element names, attributes, own text and children. Comments and layout are gone, so two equal trees build the same.
/// `PomXml` in the adapter package reads one from text.
public record XmlNode(String name, Map<String, String> attributes, String text, List<XmlNode> children) {
    public static XmlNode xmlNode(String name, Map<String, String> attributes, String text, List<XmlNode> children) {
        return new XmlNode(name, Map.copyOf(attributes), text, List.copyOf(children));
    }

    Stream<XmlNode> children(String child) {
        return children.stream()
                       .filter(node -> node.name.equals(child));
    }

    Stream<XmlNode> path(String... names) {
        var found = Stream.of(this);

        for (var child : names) {
            found = found.flatMap(node -> node.children(child));
        }

        return found;
    }

    /// The stripped text of the first child of that name, "" when there is none.
    String textOf(String child) {
        return children(child).map(XmlNode::text)
                       .findFirst()
                       .orElse("");
    }

    Stream<XmlNode> descendants() {
        return children.stream()
                       .flatMap(child -> Stream.concat(Stream.of(child),
                                                       child.descendants()));
    }

    /// The project without the `<modules>` lists of itself and its profiles: what is left changes what the module and its children build.
    XmlNode shape() {
        return without("modules",
                       children.stream().map(XmlNode::profilesShape).toList());
    }

    private static XmlNode profilesShape(XmlNode node) {
        return node.name.equals("profiles")
               ? xmlNode(node.name,
                         node.attributes,
                         node.text,
                         node.children.stream().map(profile -> profile.without("modules", profile.children)).toList())
               : node;
    }

    private XmlNode without(String dropped, List<XmlNode> from) {
        return xmlNode(name,
                       attributes,
                       text,
                       from.stream().filter(child -> !child.name.equals(dropped)).toList());
    }
}
