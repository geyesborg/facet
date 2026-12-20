package org.soutalab.facet.core.mcpatcher;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * Live CIT matching (q-facet-v041-0045): decides whether a
 * {@link CitRule} applies to a live stack and which rule wins.
 *
 * <p>Semantics follow the OptiFine form where the two originals
 * differ, per the #429-7b decomp record (D6): {@code weight} is a
 * priority, not a random choice; damage percentages convert as
 * {@code (100 * damage) / maxDamage} truncated; {@code nbt.*}
 * conditions support the {@code !} negation, the
 * {@code regex:}/{@code pattern:} value forms with their
 * case-insensitive {@code iregex:}/{@code ipattern:} counterparts, the
 * numeric {@code range:} form, the {@code exists:} presence form, and
 * the {@code count} list-size path segment. The MCPatcher
 * {@code damageMask} key is carried by {@link CitRule} and ANDed with
 * the stack damage before comparison (before the percent conversion
 * when {@code damagePercentage} is set); an explicit
 * {@code damageMask=0} ANDs every damage value to 0, while an absent
 * mask (null) leaves the damage untouched.</p>
 */
public final class CitMatcher {

    private CitMatcher() {}

    /** Priority: weight descending, then source name ascending (stable, deterministic). */
    public static final Comparator<CitRule> PRIORITY =
            Comparator.comparingInt(CitRule::weight).reversed()
                    .thenComparing(r -> r.sourceName() == null ? "" : r.sourceName());

    /** An unmodifiable rule list and its {@link #PRIORITY} order, published as one pair. */
    private record SortedRules(List<CitRule> source, CitRule[] order) {
    }

    /**
     * The last unmodifiable list {@link #resolve} sorted. The live caller
     * ({@code McPatcherRuntime.citArmorTexture}, once per armor layer per entity per frame)
     * passes the same {@code List.copyOf} instance until the next pack install, so copying
     * and re-sorting every rule of the pack on each call repeated identical work. Only a
     * list {@code List.copyOf} returns unchanged is memoised: its contents cannot change,
     * and {@link CitRule} is a record, so its sorted order cannot either.
     */
    private static volatile SortedRules lastSorted;

    /** The winning rule for a stack, or null when no rule of the wanted type matches. */
    public static CitRule resolve(List<CitRule> rules, CitRule.Type type, CitItemView stack) {
        SortedRules memo = lastSorted;
        CitRule[] sorted;
        if (memo != null && memo.source() == rules) {
            sorted = memo.order();
        } else {
            List<CitRule> frozen = List.copyOf(rules);
            sorted = frozen.toArray(new CitRule[0]);
            // Arrays.sort on objects is the same stable sort List.sort uses: equal-priority
            // rules keep their list order.
            Arrays.sort(sorted, PRIORITY);
            if (frozen == rules) {
                lastSorted = new SortedRules(rules, sorted);
            }
        }
        for (CitRule rule : sorted) {
            if (rule.type() == type && matches(rule, stack)) {
                return rule;
            }
        }
        return null;
    }

    public static boolean matches(CitRule rule, CitItemView stack) {
        return itemMatches(rule, stack)
                && damageMatches(rule, stack)
                && rule.stackMatches(stack.stackSize())
                && enchantmentsMatch(rule, stack)
                && nbtMatches(rule, stack);
    }

    private static boolean itemMatches(CitRule rule, CitItemView stack) {
        if (rule.items().isEmpty()) {
            return true;
        }
        String id = normalizeId(stack.itemId());
        for (String want : rule.items()) {
            if (normalizeId(want).equals(id)) {
                return true;
            }
        }
        return false;
    }

    /** Bare names mean the minecraft namespace; a trailing {@code :props} suffix is dropped. */
    static String normalizeId(String id) {
        if (id == null) {
            return "";
        }
        String s = id.trim().toLowerCase(Locale.ROOT);
        int props = s.indexOf(":props");
        if (props > 0 && s.indexOf(':', props + 1) < 0) {
            // only strip when it is the CIT file-name suffix form name:props
            if (s.substring(0, props).indexOf(':') >= 0) {
                s = s.substring(0, props);
            }
        }
        return s.indexOf(':') >= 0 ? s : "minecraft:" + s;
    }

    private static boolean damageMatches(CitRule rule, CitItemView stack) {
        int damage = rule.damageMask() != null ? stack.damage() & rule.damageMask() : stack.damage();
        int value;
        if (rule.damagePercent()) {
            // Same truncated form as CitItemView.damagePercent(), on the masked damage.
            value = stack.maxDamage() <= 0 ? 0 : (int) (100L * damage / stack.maxDamage());
        } else {
            value = damage;
        }
        return rule.damageMatches(value);
    }

    private static boolean enchantmentsMatch(CitRule rule, CitItemView stack) {
        List<Integer> ids = rule.enchantmentIds();
        for (int i = 0; i < ids.size(); i++) {
            Integer level = stack.enchantments().get(ids.get(i));
            if (level == null) {
                return false;
            }
            List<Integer> levels = rule.enchantmentLevels();
            if (i < levels.size() && level < levels.get(i)) {
                return false;
            }
            for (CitRule.IntRange range : rule.enchantmentLevelRanges()) {
                if (!range.contains(level)) {
                    return false;
                }
            }
        }
        // Overspan id ranges are intervals, not expanded lists: each one
        // needs at least one stack enchantment inside it (and, when level
        // intervals are present, that enchantment's level inside them).
        for (CitRule.IntRange range : rule.enchantmentIdRanges()) {
            boolean found = false;
            for (Map.Entry<Integer, Integer> e : stack.enchantments().entrySet()) {
                if (!range.contains(e.getKey())) {
                    continue;
                }
                boolean levelOk = true;
                for (CitRule.IntRange levelRange : rule.enchantmentLevelRanges()) {
                    if (!levelRange.contains(e.getValue())) {
                        levelOk = false;
                        break;
                    }
                }
                if (levelOk) {
                    found = true;
                    break;
                }
            }
            if (!found) {
                return false;
            }
        }
        return true;
    }

    private static boolean nbtMatches(CitRule rule, CitItemView stack) {
        for (Map.Entry<String, String> condition : rule.nbt().entrySet()) {
            if (!nbtConditionMatches(stack.nbt(), condition.getKey(), condition.getValue())) {
                return false;
            }
        }
        return true;
    }

    /**
     * One {@code nbt.<path>} condition. The path walks maps by key and
     * lists by numeric index, {@code *} (any element), or {@code count}
     * (the list size, per the OptiFine CIT template: "The list size is
     * named count"). A {@code count} key on a compound stays a literal
     * key lookup; only a list reads it as its size. The value form
     * is an exact string match, {@code regex:<re>} (full match),
     * {@code pattern:<glob>} ({@code *}/{@code ?} wildcards), the
     * case-insensitive {@code iregex:}/{@code ipattern:} counterparts,
     * {@code range:<ints and X-Y ranges>} (integral values only), or
     * {@code exists:true}/{@code exists:false} (whether the path is
     * defined at all), each optionally negated by a leading {@code !}
     * (OptiFine form, D6).
     */
    static boolean nbtConditionMatches(Map<String, Object> nbt, String path, String expected) {
        if (nbtValueRefusal(expected) != null) {
            return false;
        }
        boolean negate = expected != null && expected.startsWith("!");
        String want = negate ? expected.substring(1) : expected;
        List<Object> values = new ArrayList<>();
        collect(nbt, path.split("\\."), 0, values);
        if (want != null && want.startsWith("exists:")) {
            // Presence, not value: exists:true matches when the path is
            // defined (for a * segment, when any element defines it),
            // exists:false when it is not. The refusal check above has
            // already limited the body to true/false.
            boolean present = !values.isEmpty();
            boolean wanted = want.substring("exists:".length()).equals("true");
            return negate != (present == wanted);
        }
        boolean any = false;
        for (Object value : values) {
            if (valueMatches(value, want)) {
                any = true;
                break;
            }
        }
        return negate != any;
    }

    private static void collect(Object node, String[] parts, int depth, List<Object> out) {
        if (node == null) {
            return;
        }
        if (depth == parts.length) {
            out.add(node);
            return;
        }
        String part = parts[depth];
        if (node instanceof Map<?, ?> map) {
            collect(map.get(part), parts, depth + 1, out);
        } else if (node instanceof List<?> list) {
            if (part.equals("count")) {
                collect(list.size(), parts, depth + 1, out);
            } else if (part.equals("*")) {
                for (Object element : list) {
                    collect(element, parts, depth + 1, out);
                }
            } else {
                try {
                    int index = Integer.parseInt(part);
                    if (index >= 0 && index < list.size()) {
                        collect(list.get(index), parts, depth + 1, out);
                    }
                } catch (NumberFormatException ignored) {
                    // a non-numeric segment on a list matches nothing
                }
            }
        }
    }

    /**
     * Why an {@code nbt.*} value cannot be matched exactly, or null when it can. The value
     * forms Facet implements are plain text, {@code pattern:}/{@code ipattern:},
     * {@code regex:}/{@code iregex:}, {@code range:} and {@code exists:}, each
     * optionally negated with a leading {@code !}; a {@code regex:}/{@code iregex:}
     * must compile, a {@code range:} must parse, and an {@code exists:} body must
     * be exactly {@code true} or {@code false}.
     */
    static String nbtValueRefusal(String expected) {
        if (expected == null) {
            return null;
        }
        String want = expected.startsWith("!") ? expected.substring(1) : expected;
        for (String unsupported : new String[]{"raw:"}) {
            if (want.startsWith(unsupported)) {
                return unsupported + " values are not supported";
            }
        }
        for (String regexForm : new String[]{"regex:", "iregex:"}) {
            if (want.startsWith(regexForm)) {
                try {
                    Pattern.compile(want.substring(regexForm.length()));
                } catch (PatternSyntaxException e) {
                    return "invalid regex (" + e.getDescription() + ")";
                }
            }
        }
        if (want.startsWith("range:") && parseRange(want.substring("range:".length())) == null) {
            return "invalid range (" + want.substring("range:".length()) + ")";
        }
        if (want.startsWith("exists:")) {
            String body = want.substring("exists:".length());
            if (!body.equals("true") && !body.equals("false")) {
                return "invalid exists (" + body + ")";
            }
        }
        return null;
    }

    private static boolean valueMatches(Object value, String want) {
        if (value == null || want == null) {
            return false;
        }
        String actual = stringForm(value);
        if (want.startsWith("regex:")) {
            return Pattern.compile(want.substring("regex:".length())).matcher(actual).matches();
        }
        if (want.startsWith("iregex:")) {
            return Pattern.compile(want.substring("iregex:".length()),
                    Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE).matcher(actual).matches();
        }
        if (want.startsWith("pattern:")) {
            return globMatches(want.substring("pattern:".length()), actual, false);
        }
        if (want.startsWith("ipattern:")) {
            return globMatches(want.substring("ipattern:".length()), actual, true);
        }
        if (want.startsWith("range:")) {
            return rangeMatches(value, want.substring("range:".length()));
        }
        return actual.equals(want);
    }

    /**
     * Parses a {@code range:} body: a space-delimited list of plain
     * integers and {@code X-Y} ranges, in any order (OptiDocs form).
     * A missing upper bound means 65535, negative bounds are
     * parenthesised ({@code (-9)-(-5)}), and a leading {@code -} alone
     * is a plain negative integer, not a range. Returns the
     * {@code [lo, hi]} pairs, or null when any token is malformed,
     * reversed, or out of {@code long} range, so the rule refuses at
     * parse instead of matching nothing silently.
     */
    static List<long[]> parseRange(String spec) {
        if (spec == null || spec.isBlank()) {
            return null;
        }
        List<long[]> ranges = new ArrayList<>();
        for (String token : spec.trim().split("\\s+")) {
            try {
                if (token.matches("-?\\d+")) {
                    long value = Long.parseLong(token);
                    ranges.add(new long[]{value, value});
                    continue;
                }
                java.util.regex.Matcher m = Pattern
                        .compile("(\\(-\\d+\\)|\\d+)-(\\(-\\d+\\)|\\d+)?")
                        .matcher(token);
                if (!m.matches()) {
                    return null;
                }
                long lo = rangeBound(m.group(1));
                long hi = m.group(2) == null ? 65535L : rangeBound(m.group(2));
                if (lo > hi) {
                    return null;
                }
                ranges.add(new long[]{lo, hi});
            } catch (NumberFormatException e) {
                return null;
            }
        }
        return ranges.isEmpty() ? null : ranges;
    }

    private static long rangeBound(String bound) {
        return Long.parseLong(bound.startsWith("(")
                ? bound.substring(1, bound.length() - 1) : bound);
    }

    /**
     * An integral tag inside any {@code range:} pair. Float/double and
     * string tags never match: the form checks an integer value, and
     * truncating 5.9 to 5 would match more than the file says.
     */
    private static boolean rangeMatches(Object value, String spec) {
        if (!(value instanceof Byte || value instanceof Short
                || value instanceof Integer || value instanceof Long)) {
            return false;
        }
        List<long[]> ranges = parseRange(spec);
        if (ranges == null) {
            return false;
        }
        long actual = ((Number) value).longValue();
        for (long[] range : ranges) {
            if (actual >= range[0] && actual <= range[1]) {
                return true;
            }
        }
        return false;
    }

    private static String stringForm(Object value) {
        // Keep each numeric tag's own type: widening a float to double
        // stringifies 0.1f as 0.10000000149011612, and routing a long
        // through double loses digits above 2^53, so exact nbt.* values
        // written by a pack could never match. Integral tags compare
        // without a decimal point; float/double tags keep theirs.
        if (value instanceof Float f) {
            return Float.toString(f);
        }
        if (value instanceof Double d) {
            return Double.toString(d);
        }
        if (value instanceof Number number) {
            return Long.toString(number.longValue());
        }
        return String.valueOf(value);
    }

    static boolean globMatches(String glob, String value) {
        return globMatches(glob, value, false);
    }

    private static boolean globMatches(String glob, String value, boolean caseInsensitive) {
        StringBuilder regex = new StringBuilder();
        for (char c : glob.toCharArray()) {
            switch (c) {
                case '*' -> regex.append(".*");
                case '?' -> regex.append('.');
                default -> regex.append(Pattern.quote(String.valueOf(c)));
            }
        }
        int flags = caseInsensitive ? Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE : 0;
        return Pattern.compile(regex.toString(), flags).matcher(value).matches();
    }
}
