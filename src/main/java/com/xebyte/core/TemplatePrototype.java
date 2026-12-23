package com.xebyte.core;

import java.util.ArrayList;
import java.util.List;

/**
 * Rewrites a C++ prototype so Ghidra's {@code FunctionSignatureParser} can read it.
 *
 * <p>That parser takes the function name to be the last whitespace-delimited token before the
 * first {@code '('}, and splits the argument list on every {@code ','}. A template argument
 * list such as {@code Foo<int, char>} therefore breaks it, in the function name
 * ({@code Foo<int, char>::Bar}) as much as in a parameter type
 * ({@code Foo<int, char> *p}). This class swaps both for stand-ins the parser accepts and
 * records what the caller has to put back once parsing is done.
 *
 * <p>The function name is only ever parsed and discarded, so it is replaced outright.
 * A parameter that contains a template argument list is replaced by {@code int}; the caller
 * resolves the original type itself and overwrites the parsed parameter at the same index.
 */
public final class TemplatePrototype {

    /** A parameter whose type text the signature parser could not handle. */
    public record MaskedParam(int index, String typeText, String name) {}

    private static final String NAME_PLACEHOLDER = "__TPL_NAME__";

    private final String masked;
    private final String functionName;
    private final List<MaskedParam> params;

    private TemplatePrototype(String masked, String functionName, List<MaskedParam> params) {
        this.masked = masked;
        this.functionName = functionName;
        this.params = params;
    }

    /** Prototype text the signature parser accepts. */
    public String masked() { return masked; }

    /** Unqualified function name from the original text, or {@code null} if the name was left alone. */
    public String functionName() { return functionName; }

    public List<MaskedParam> params() { return params; }

    /**
     * @return the masked form, or {@code null} when the prototype has no template argument
     *         list that the parser would trip over
     */
    public static TemplatePrototype mask(String prototype) {
        if (prototype == null) {
            return null;
        }
        int open = firstParen(prototype);
        int close = prototype.lastIndexOf(')');
        if (open < 0 || close < open) {
            return null;
        }

        String head = prototype.substring(0, open);
        String args = prototype.substring(open + 1, close);
        String tail = prototype.substring(close + 1);

        String maskedHead = head;
        String functionName = null;
        List<int[]> tokens = split(head, false);
        if (!tokens.isEmpty()) {
            int[] last = tokens.get(tokens.size() - 1);
            String name = head.substring(last[0], last[1]);
            if (name.indexOf(',') >= 0 || containsWhitespace(name)) {
                maskedHead = head.substring(0, last[0]) + NAME_PLACEHOLDER;
                functionName = unqualified(name);
            }
        }

        List<MaskedParam> maskedParams = new ArrayList<>();
        StringBuilder maskedArgs = new StringBuilder();
        List<int[]> segments = split(args, true);
        for (int i = 0; i < segments.size(); i++) {
            int[] seg = segments.get(i);
            String text = args.substring(seg[0], seg[1]).trim();
            if (i > 0) {
                maskedArgs.append(", ");
            }
            if (text.indexOf('<') >= 0 && text.indexOf(',') >= 0) {
                maskedParams.add(describe(i, text));
                maskedArgs.append("int __tpl").append(i);
            } else {
                maskedArgs.append(text);
            }
        }

        if (functionName == null && maskedParams.isEmpty()) {
            return null;
        }
        return new TemplatePrototype(maskedHead + "(" + maskedArgs + ")" + tail,
                functionName, List.copyOf(maskedParams));
    }

    private static MaskedParam describe(int index, String text) {
        int afterTemplate = text.lastIndexOf('>') + 1;
        String rest = text.substring(afterTemplate);
        int sep = Math.max(rest.lastIndexOf(' '), Math.max(rest.lastIndexOf('*'), rest.lastIndexOf('&')));
        if (sep < 0) {
            return new MaskedParam(index, text, null);
        }
        String name = rest.substring(sep + 1).trim();
        if (name.isEmpty() || name.equals("const") || name.equals("volatile")) {
            return new MaskedParam(index, text, null);
        }
        return new MaskedParam(index, text.substring(0, afterTemplate + sep + 1).trim(), name);
    }

    /** The last {@code ::}-separated segment that is not inside a template argument list. */
    private static String unqualified(String name) {
        int angle = 0;
        int segmentStart = 0;
        for (int i = 0; i < name.length(); i++) {
            int operatorEnd = operatorSymbolEnd(name, i);
            if (operatorEnd >= 0) {
                i = operatorEnd;
                continue;
            }
            char c = name.charAt(i);
            if (c == '<') {
                angle++;
            } else if (c == '>' && angle > 0) {
                angle--;
            } else if (c == ':' && angle == 0 && i + 1 < name.length() && name.charAt(i + 1) == ':') {
                segmentStart = i + 2;
                i++;
            }
        }
        return name.substring(segmentStart);
    }

    private static int firstParen(String text) {
        int angle = 0;
        for (int i = 0; i < text.length(); i++) {
            int operatorEnd = operatorSymbolEnd(text, i);
            if (operatorEnd >= 0) {
                i = operatorEnd;
                continue;
            }
            char c = text.charAt(i);
            if (c == '<') {
                angle++;
            } else if (c == '>' && angle > 0) {
                angle--;
            } else if (c == '(' && angle == 0) {
                return i;
            }
        }
        return -1;
    }

    /**
     * Splits at top-level whitespace, or at top-level commas, ignoring anything nested in
     * {@code <>}, {@code ()} or {@code []}.
     *
     * @return {start, end} index pairs; empty segments are dropped
     */
    private static List<int[]> split(String text, boolean byComma) {
        List<int[]> out = new ArrayList<>();
        int angle = 0;
        int nested = 0;
        int start = 0;
        for (int i = 0; i < text.length(); i++) {
            int operatorEnd = operatorSymbolEnd(text, i);
            if (operatorEnd >= 0) {
                i = operatorEnd;
                continue;
            }
            char c = text.charAt(i);
            if (c == '<') {
                angle++;
            } else if (c == '>' && angle > 0) {
                angle--;
            } else if (c == '(' || c == '[') {
                nested++;
            } else if ((c == ')' || c == ']') && nested > 0) {
                nested--;
            } else if (angle == 0 && nested == 0
                    && (byComma ? c == ',' : Character.isWhitespace(c))) {
                if (i > start) {
                    out.add(new int[] {start, i});
                }
                start = i + 1;
            }
        }
        if (text.length() > start && !text.substring(start).isBlank()) {
            out.add(new int[] {start, text.length()});
        }
        return out;
    }

    /**
     * {@code operator<}, {@code operator<<}, {@code operator->} and friends use angle brackets
     * as an operator name, not as a template argument list.
     *
     * @return the index of the last character of the operator symbol if {@code index} starts
     *         one, otherwise -1
     */
    private static int operatorSymbolEnd(String text, int index) {
        char c = text.charAt(index);
        if (c != '<' && c != '>' && c != '-' && c != '=') {
            return -1;
        }
        int end = index;
        while (end > 0 && Character.isWhitespace(text.charAt(end - 1))) {
            end--;
        }
        int wordStart = end;
        while (wordStart > 0 && isIdentifierChar(text.charAt(wordStart - 1))) {
            wordStart--;
        }
        if (!text.substring(wordStart, end).equals("operator")) {
            return -1;
        }
        int symbolEnd = index;
        while (symbolEnd + 1 < text.length() && symbolEnd - index < 2
                && "<>=-".indexOf(text.charAt(symbolEnd + 1)) >= 0) {
            symbolEnd++;
        }
        return symbolEnd;
    }

    private static boolean isIdentifierChar(char c) {
        return Character.isLetterOrDigit(c) || c == '_' || c == '$';
    }

    private static boolean containsWhitespace(String text) {
        for (int i = 0; i < text.length(); i++) {
            if (Character.isWhitespace(text.charAt(i))) {
                return true;
            }
        }
        return false;
    }
}
