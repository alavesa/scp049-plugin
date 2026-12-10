package fi.alavesa.scp049.bbmodel;

/**
 * Evaluates the simple expressions Blockbench allows in a keyframe value: numbers, + - * / %, unary signs and
 * parentheses ("2*3", "-(1+0.5)/2"). Anything else - Molang variables, functions - is rejected with a
 * {@link NumberFormatException}, so the caller can ignore that keyframe with a clear reason.
 */
public final class Expr {

    private final String text;
    private int pos;

    private Expr(String text) { this.text = text; }

    /** @throws NumberFormatException when {@code text} is not a plain arithmetic expression */
    public static double eval(String text) {
        Expr e = new Expr(text.trim());
        double value = e.sum();
        e.skipSpaces();
        if (e.pos != e.text.length()) throw e.error("unexpected '" + e.text.charAt(e.pos) + "'");
        if (Double.isNaN(value) || Double.isInfinite(value)) throw e.error("the result is not a finite number");
        return value;
    }

    private double sum() {
        double v = product();
        while (true) {
            skipSpaces();
            if (accept('+')) v += product();
            else if (accept('-')) v -= product();
            else return v;
        }
    }

    private double product() {
        double v = unary();
        while (true) {
            skipSpaces();
            if (accept('*')) v *= unary();
            else if (accept('/')) v /= unary();
            else if (accept('%')) v %= unary();
            else return v;
        }
    }

    private double unary() {
        skipSpaces();
        if (accept('-')) return -unary();
        if (accept('+')) return unary();
        return primary();
    }

    private double primary() {
        skipSpaces();
        if (accept('(')) {
            double v = sum();
            skipSpaces();
            if (!accept(')')) throw error("missing ')'");
            return v;
        }
        int start = pos;
        while (pos < text.length() && (Character.isDigit(text.charAt(pos)) || text.charAt(pos) == '.')) pos++;
        if (pos < text.length() && (text.charAt(pos) == 'e' || text.charAt(pos) == 'E') && pos > start) {
            int save = pos;
            pos++;
            if (pos < text.length() && (text.charAt(pos) == '+' || text.charAt(pos) == '-')) pos++;
            int digits = pos;
            while (pos < text.length() && Character.isDigit(text.charAt(pos))) pos++;
            if (digits == pos) pos = save;
        }
        if (start == pos) throw error(pos < text.length() ? "unexpected '" + text.charAt(pos) + "'" : "the expression ends too early");
        return Double.parseDouble(text.substring(start, pos));
    }

    private boolean accept(char c) {
        if (pos < text.length() && text.charAt(pos) == c) {
            pos++;
            return true;
        }
        return false;
    }

    private void skipSpaces() {
        while (pos < text.length() && text.charAt(pos) == ' ') pos++;
    }

    private NumberFormatException error(String why) {
        return new NumberFormatException("'" + text + "' is not a plain arithmetic expression: " + why);
    }
}
