package org.pragmatica.temper.v2.cli.prove;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import javax.xml.parsers.DocumentBuilderFactory;

import org.pragmatica.lang.Functions.ThrowingFn0;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.cli.Refusal;

import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.xml.sax.helpers.DefaultHandler;


/// A pom as a value: element names, attributes, own text and children. Comments and layout are gone, so two equal trees build the same.
/// A pom is untrusted input: a DOCTYPE, and with it every entity, is refused, and nesting deeper than `MAX_DEPTH` too.
record XmlNode(String name, Map<String, String> attributes, String text, List<XmlNode> children) {
    private static final int MAX_DEPTH = 200;

    static XmlNode xmlNode(String name, Map<String, String> attributes, String text, List<XmlNode> children) {
        return new XmlNode(name, Map.copyOf(attributes), text, List.copyOf(children));
    }

    static Result<XmlNode> parse(String file, String text) {
        return Result.lift(failure -> Refusal.usage("cannot parse " + file + ": " + failure.getMessage()),
                           (ThrowingFn0<XmlNode>)() -> read(text));
    }

    private static XmlNode read(String text) throws Exception {
        var factory = DocumentBuilderFactory.newInstance();

        factory.setNamespaceAware(true);
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
        factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
        factory.setXIncludeAware(false);
        factory.setExpandEntityReferences(false);
        var builder = factory.newDocumentBuilder();
        // The default handler rethrows a fatal error without also printing it to standard error.
        builder.setErrorHandler(new DefaultHandler());

        return convert(builder.parse(new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8)))
                              .getDocumentElement(),
                       0);
    }

    private static XmlNode convert(Element element, int depth) throws Exception {
        if (depth > MAX_DEPTH) {
            throw new IllegalStateException("elements nested deeper than " + MAX_DEPTH);
        }

        var attributes = new TreeMap<String, String>();
        var declared = element.getAttributes();

        IntStream.range(0,
                        declared.getLength())
                 .forEach(i -> attributes.put(declared.item(i).getNodeName(),
                                              declared.item(i).getNodeValue()));
        var own = new StringBuilder();
        var children = new ArrayList<XmlNode>();

        for (var node = element.getFirstChild(); node != null; node = node.getNextSibling()) {
            if (node instanceof Element child) {
                children.add(convert(child, depth + 1));
            } else if (node.getNodeType() == Node.TEXT_NODE || node.getNodeType() == Node.CDATA_SECTION_NODE) {
                own.append(node.getNodeValue());
            }
        }

        var name = element.getLocalName() == null
                   ? element.getNodeName()
                   : element.getLocalName();

        return xmlNode(name,
                       attributes,
                       own.toString().strip(),
                       children);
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
