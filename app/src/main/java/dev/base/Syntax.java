package dev.base;

import io.noties.prism4j.Prism4j;
import io.noties.prism4j.annotations.PrismBundle;
import java.util.ArrayList;
import java.util.List;

@PrismBundle(include = {"python", "javascript", "markup", "css", "json", "kotlin", "clike"})
public final class Syntax {
    private final Prism4j prism = new Prism4j(new GrammarLocatorDef());

    public List<int[]> colors(String text, String language) {
        List<int[]> spans = new ArrayList<>();
        Prism4j.Grammar grammar = prism.grammar(language);
        if (grammar != null) collect(prism.tokenize(text, grammar), spans, 0, 0);
        return spans;
    }

    private int collect(List<? extends Prism4j.Node> nodes, List<int[]> spans, int offset, int color) {
        for (Prism4j.Node node : nodes) {
            if (node instanceof Prism4j.Text) {
                int end = offset + ((Prism4j.Text) node).literal().length();
                if (color != 0 && end > offset) spans.add(new int[]{offset, end, color});
                offset = end;
            } else {
                Prism4j.Syntax token = (Prism4j.Syntax) node;
                int next = color;
                switch (token.type()) {
                    case "comment": next = 0xff92a4bc; break;
                    case "keyword": case "tag": case "atrule": next = 0xffd5a5ff; break;
                    case "string": case "attr-value": case "char": next = 0xff97e8b3; break;
                    case "function": case "class-name": case "selector": next = 0xff86dafe; break;
                    case "number": case "boolean": case "constant": next = 0xffffb986; break;
                    case "property": case "attr-name": case "builtin": next = 0xfff4db86; break;
                    case "operator": next = 0xffff94ab; break;
                }
                offset = collect(token.children(), spans, offset, next);
            }
        }
        return offset;
    }
}
