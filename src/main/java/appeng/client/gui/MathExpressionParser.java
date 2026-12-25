package appeng.client.gui;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.DecimalFormat;
import java.text.ParsePosition;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

public class MathExpressionParser {
    private static final BigDecimal THIRTY = BigDecimal.valueOf(30);
    private static final BigDecimal ONE_BILLION = BigDecimal.valueOf(1e9);
    private static final BigDecimal MAX_SHIFT = BigDecimal.valueOf(64);
    // Chained powers of fractions can grow the scale exponentially even in a 20-character field.
    private static final int MAX_POWER_SCALE = 4096;
    private static final BigDecimal THOUSAND = BigDecimal.valueOf(1_000L);
    private static final BigDecimal MILLION = BigDecimal.valueOf(1_000_000L);
    private static final BigDecimal BILLION = BigDecimal.valueOf(1_000_000_000L);
    private static final BigDecimal TRILLION = BigDecimal.valueOf(1_000_000_000_000L);
    private static final BigDecimal QUADRILLION = BigDecimal.valueOf(1_000_000_000_000_000L);

    public static Optional<BigDecimal> parse(String expression, DecimalFormat decimalFormat) {
        // DecimalFormat consumes uppercase E itself, bypassing our exponent bounds.
        expression = expression.replace('E', 'e');
        // Parse using the Shunting Yard Algorithm
        List<Object> output = new ArrayList<>();
        ArrayDeque<Character> operatorStack = new ArrayDeque<>();
        boolean wasNumberOrRightBracket = false;
        int len = expression.length();

        for (int i = 0; i < len;) {
            char ch = expression.charAt(i);
            if (Character.isWhitespace(ch)) {
                i++;
                continue;
            }

            if (!wasNumberOrRightBracket && ch != '-') {
                var position = new ParsePosition(i);
                Number parsedNumber = decimalFormat.parse(expression, position);
                if (position.getErrorIndex() == -1 && position.getIndex() > i) {
                    if (!(parsedNumber instanceof BigDecimal decimal)) {
                        // NaN or infinity
                        return Optional.empty();
                    }
                    i = position.getIndex();
                    if (i < len && expression.charAt(i) == 'e') {
                        int mark = i;
                        i++;
                        int expStart = i;
                        if (i < len && (expression.charAt(i) == '+' || expression.charAt(i) == '-')) {
                            i++;
                        }
                        if (i < len && Character.isDigit(expression.charAt(i))) {
                            while (i < len && Character.isDigit(expression.charAt(i))) {
                                i++;
                            }
                            try {
                                int exp = Integer.parseInt(expression.substring(expStart, i));
                                if (exp < -100 || exp > 100) {
                                    return Optional.empty();
                                }
                                decimal = decimal.scaleByPowerOfTen(exp);
                            } catch (NumberFormatException e) {
                                return Optional.empty();
                            }
                        } else {
                            i = mark;
                        }
                    }
                    if (i < len) {
                        BigDecimal unit = unitMultiplier(expression.charAt(i));
                        if (unit != null) {
                            decimal = decimal.multiply(unit);
                            i++;
                        }
                    }
                    output.add(decimal);
                    wasNumberOrRightBracket = true;
                    continue;
                }
            }

            if (!wasNumberOrRightBracket && ch != '(' && ch != '-') {
                return Optional.empty();
            }
            if (ch == 'u' || ch == '(' && wasNumberOrRightBracket) {
                return Optional.empty();
            }
            char currentOperator = ch;
            if (ch == '<' || ch == '>') {
                if (i + 1 == len || expression.charAt(i + 1) != ch) {
                    return Optional.empty();
                }
                i++;
            } else if (currentOperator == '-' && !wasNumberOrRightBracket) {
                currentOperator = 'u'; // unary minus
            }

            wasNumberOrRightBracket = false;

            switch (currentOperator) {
                case '(', 'u' -> operatorStack.push(currentOperator);
                case ')' -> {
                    while (true) {
                        if (operatorStack.isEmpty()) {
                            return Optional.empty(); // mismatched parenthesis
                        }
                        char operator = operatorStack.pop();
                        if (operator == '(') {
                            break;
                        }
                        output.add(operator);
                    }
                    wasNumberOrRightBracket = true;
                }
                case '+', '-', '*', '/', '^', '<', '>' -> {
                    while (!operatorStack.isEmpty()) {
                        char operator = operatorStack.peek();
                        if (operator != '(' && precedenceCheck(operator, currentOperator)) {
                            operatorStack.pop();
                            output.add(operator);
                        } else {
                            break;
                        }
                    }
                    operatorStack.push(currentOperator);
                }
                default -> {
                    return Optional.empty();
                }
            }
            i++;
        }

        while (!operatorStack.isEmpty()) {
            char operator = operatorStack.pop();
            if (operator == '(') {
                return Optional.empty();
            }
            output.add(operator);
        }

        ArrayDeque<BigDecimal> number = new ArrayDeque<>();

        for (Object object : output) {
            if (object instanceof BigDecimal bigDecimal) {
                number.push(bigDecimal);
            } else {
                char currentOperator = (char) object;
                if (currentOperator == 'u') {
                    if (number.isEmpty()) {
                        return Optional.empty();
                    }
                    number.push(number.pop().negate());
                    continue;
                }
                if (number.size() < 2) {
                    return Optional.empty();
                }
                BigDecimal right = number.pop();
                BigDecimal left = number.pop();
                switch (currentOperator) {
                    case '+' -> number.push(left.add(right));
                    case '*' -> number.push(left.multiply(right));
                    case '-' -> number.push(left.subtract(right));
                    case '/' -> {
                        if (right.compareTo(BigDecimal.ZERO) == 0) {
                            return Optional.empty(); // division by zero
                        }
                        number.push(left.divide(right, 8, RoundingMode.FLOOR));
                    }
                    case '^' -> {
                        right = right.stripTrailingZeros();
                        if (right.scale() > 0 || right.compareTo(BigDecimal.ZERO) < 0) {
                            return Optional.empty();
                        }
                        if (right.compareTo(THIRTY) > 0 || left.abs().compareTo(ONE_BILLION) > 0) {
                            return Optional.empty();
                        }
                        int exponent = right.intValueExact();
                        left = left.stripTrailingZeros();
                        if ((long) left.scale() * exponent > MAX_POWER_SCALE) {
                            return Optional.empty();
                        }
                        number.push(left.pow(exponent));
                    }
                    case '<', '>' -> {
                        left = left.stripTrailingZeros();
                        right = right.stripTrailingZeros();
                        if (left.scale() > 0 || right.scale() > 0 || right.compareTo(BigDecimal.ZERO) < 0) {
                            return Optional.empty();
                        }
                        if (right.compareTo(MAX_SHIFT) > 0) {
                            return Optional.empty();
                        }
                        int shift = right.intValueExact();
                        var base = left.toBigIntegerExact();
                        number.push(new BigDecimal(currentOperator == '<'
                                ? base.shiftLeft(shift)
                                : base.shiftRight(shift)));
                    }
                    default -> {
                        return Optional.empty();
                    }
                }
            }
        }

        if (number.size() != 1) {
            return Optional.empty();
        }
        return Optional.of(number.pop().stripTrailingZeros());
    }

    private static BigDecimal unitMultiplier(char suffix) {
        return switch (suffix) {
            case 'k', 'K' -> THOUSAND;
            case 'm', 'M' -> MILLION;
            case 'g', 'G' -> BILLION;
            case 't', 'T' -> TRILLION;
            case 'p', 'P' -> QUADRILLION;
            default -> null;
        };
    }

    private static int getPrecedence(char operator) {
        return switch (operator) {
            case '^' -> -1;
            case 'u' -> 0;
            case '/', '*' -> 1;
            case '+', '-' -> 2;
            case '<', '>' -> 3;
            default -> throw new IllegalArgumentException("Invalid Operator : " + operator);
        };
    }

    private static boolean precedenceCheck(char first, char second) {
        if (first == 'u' && second == 'u') {
            return false;
        }
        return getPrecedence(first) <= getPrecedence(second);
    }
}
