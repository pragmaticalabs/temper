package org.pragmatica.temper.v2.cli.prove.adapter;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.cli.Refusal;
import org.pragmatica.temper.v2.cli.prove.XmlNode;
import org.pragmatica.temper.v2.cli.prove.XmlReader;

import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.xml.sax.helpers.DefaultHandler;


/// Reads a pom from text. A pom is untrusted input: a DOCTYPE, and with it every entity, is refused, and nesting deeper than
/// `MAX_DEPTH` too.
public record PomXml() implements XmlReader {
    private static final int MAX_DEPTH = 200;

    private static final Map<String, Boolean> FEATURES = Map.of("http://apache.org/xml/features/disallow-doctype-decl",
                                                                true,
                                                                "http://xml.org/sax/features/external-general-entities",
                                                                false,
                                                                "http://xml.org/sax/features/external-parameter-entities",
                                                                false);

    public static PomXml pomXml() {
        return new PomXml();
    }

    @Override
    public Result<XmlNode> read(String file, String text) {
        return hardened().flatMap(factory -> document(factory, text))
                       .flatMap(root -> tree(root, 0))
                       .mapError(cause -> Refusal.usage("cannot parse " + file + ": " + cause.message()));
    }

    private static Result<DocumentBuilderFactory> hardened() {
        var factory = DocumentBuilderFactory.newInstance();

        factory.setNamespaceAware(true);
        factory.setXIncludeAware(false);
        factory.setExpandEntityReferences(false);

        return Result.allOf(FEATURES.entrySet()
                                    .stream()
                                    .map(feature -> set(factory,
                                                        feature.getKey(),
                                                        feature.getValue()))
                                    .toList()).map(_ -> factory);
    }

    private static Result<Unit> set(DocumentBuilderFactory factory, String feature, boolean value) {
        return Result.lift(PomXml::failed, () -> factory.setFeature(feature, value));
    }

    private static Result<Element> document(DocumentBuilderFactory factory, String text) {
        return Result.lift(PomXml::failed, factory::newDocumentBuilder).flatMap(builder -> parsed(builder, text));
    }

    /// The default handler rethrows a fatal error without also printing it to standard error.
    private static Result<Element> parsed(DocumentBuilder builder, String text) {
        builder.setErrorHandler(new DefaultHandler());

        return Result.lift(PomXml::failed,
                           () -> builder.parse(new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8)))
                                        .getDocumentElement());
    }

    private static Cause failed(Throwable failure) {
        return Refusal.usage(failure.getMessage());
    }

    private static Result<XmlNode> tree(Element element, int depth) {
        if (depth > MAX_DEPTH) {
            return Refusal.usage("elements nested deeper than " + MAX_DEPTH).result();
        }

        return Result.allOf(nodes(element).filter(Element.class::isInstance)
                                 .map(child -> tree((Element) child,
                                                    depth + 1))
                                 .toList()).map(children -> XmlNode.xmlNode(name(element),
                                                                            attributes(element),
                                                                            text(element),
                                                                            children));
    }

    private static Stream<Node> nodes(Element element) {
        var children = element.getChildNodes();

        return IntStream.range(0,
                               children.getLength())
                        .mapToObj(children::item);
    }

    private static Map<String, String> attributes(Element element) {
        var declared = element.getAttributes();

        return IntStream.range(0,
                               declared.getLength())
                        .mapToObj(declared::item)
                        .collect(Collectors.toMap(Node::getNodeName, Node::getNodeValue));
    }

    private static String text(Element element) {
        return nodes(element).filter(node -> node.getNodeType() == Node.TEXT_NODE || node.getNodeType() == Node.CDATA_SECTION_NODE)
                    .map(Node::getNodeValue)
                    .collect(Collectors.joining())
                    .strip();
    }

    private static String name(Element element) {
        return Option.option(element.getLocalName()).or(element.getNodeName());
    }
}
