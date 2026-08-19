/*
 * NaviEaver: measures the dark theme instead of eyeballing it.
 *
 * Picking dark colours by eye went wrong twice while this theme was built: values that looked
 * fine were 2.3:1 (grid NULL) and 1.06:1 (the selected filter row), and a "contrast ratio" check
 * reported two clearly different colours as identical because that metric only sees luminance.
 * So this checks both: WCAG contrast for anything that is text, and CIE76 dE for anything that
 * only has to be *distinguishable* (grid lines, selection bands, one data type vs another).
 *
 * Run from the repo root - Java 21 single-file mode, no compile step:
 *   java tools/checks/DarkThemeContrastCheck.java
 *
 * Exits 1 and prints the offending rows if the dark palette regresses.
 */

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class DarkThemeContrastCheck {

    private static final Path DATA_CSS =
        Path.of("plugins/org.jkiss.dbeaver.ui.editors.data/css/e4-dark-data-editor.css");
    private static final Path CORE_CSS =
        Path.of("plugins/org.jkiss.dbeaver.core/css/e4-dark_dbeaver_prefstyle.css");

    private static final String PRE = "org.jkiss.dbeaver.sql.resultset.";

    /** Text has to be readable: WCAG AA is 4.5:1 for normal-size text. */
    private static final double AA = 4.5;
    /** Deliberately muted text (placeholder, disabled) - still readable, still clearly secondary. */
    private static final double MUTED = 4.0;
    /** Non-text that only needs to be seen as a separate surface. */
    private static final double DISTINCT_DE = 10.0;

    private record RGB(int r, int g, int b) {
        @Override
        public String toString() {
            return String.format("#%02x%02x%02x", r, g, b);
        }
    }

    private static final List<String> failures = new ArrayList<>();

    public static void main(String[] args) throws IOException {
        Map<String, RGB> dark = parsePrefs(Files.readString(DATA_CSS));
        Map<String, RGB> core = parsePrefs(Files.readString(CORE_CSS));

        RGB gridBg = require(core, "AbstractTextEditor.Color.Background",
            "the grid/editor background the dark theme writes");
        RGB gridFg = require(core, "AbstractTextEditor.Color.Foreground", "default editor text");
        RGB panelBg = require(dark, PRE + "filter.panel.background", "filter panel surface");

        System.out.println("surfaces: grid " + gridBg + "   filter panel " + panelBg);

        System.out.println("\n-- text on the grid (needs " + AA + ":1) --");
        for (String id : List.of("color.string.foreground", "color.numeric.foreground",
            "color.datetime.foreground", "color.boolean.foreground", "color.binary.foreground",
            "color.null.foreground")) {
            contrast(id, dark.get(PRE + id), gridBg, AA);
        }
        contrast("color.header.foreground", dark.get(PRE + "color.header.foreground"),
            require(dark, PRE + "color.header.background", "grid header"), AA);

        System.out.println("\n-- text in the filter panel (needs " + AA + ":1) --");
        for (String id : List.of("filter.value.foreground", "filter.field.foreground",
            "filter.operator.foreground", "filter.paren.foreground", "filter.danger.foreground")) {
            contrast(id, dark.get(PRE + id), panelBg, AA);
        }
        System.out.println("\n-- deliberately muted text (needs " + MUTED + ":1) --");
        for (String id : List.of("filter.placeholder.foreground", "filter.disabled.foreground")) {
            contrast(id, dark.get(PRE + id), panelBg, MUTED);
        }

        System.out.println("\n-- surfaces that only need to be distinguishable (dE >= "
            + DISTINCT_DE + ") --");
        distinct("grid line vs cell", dark.get(PRE + "color.lines.normal"), gridBg, DISTINCT_DE);
        distinct("selected filter row vs panel",
            dark.get(PRE + "filter.row.selection.background"), panelBg, 15.0);
        distinct("drag handle vs panel",
            dark.get(PRE + "filter.drag.handle.background"), panelBg, DISTINCT_DE);

        System.out.println("\n-- one data type must not read as another (dE >= "
            + DISTINCT_DE + ") --");
        var types = new LinkedHashMap<String, RGB>();
        for (String id : List.of("color.string.foreground", "color.numeric.foreground",
            "color.datetime.foreground", "color.boolean.foreground", "color.binary.foreground",
            "color.null.foreground")) {
            types.put(id.replace("color.", "").replace(".foreground", ""), dark.get(PRE + id));
        }
        var names = new ArrayList<>(types.keySet());
        double worst = Double.MAX_VALUE;
        String worstPair = "";
        for (int i = 0; i < names.size(); i++) {
            for (int j = i + 1; j < names.size(); j++) {
                double d = deltaE(types.get(names.get(i)), types.get(names.get(j)));
                if (d < worst) {
                    worst = d;
                    worstPair = names.get(i) + " vs " + names.get(j);
                }
            }
        }
        report(String.format("closest pair: %-28s", worstPair), String.format("dE=%5.1f", worst),
            worst >= DISTINCT_DE);

        // The status-bar toggles are the one place where the colour we set is not the colour that
        // appears: Windows blends its checked highlight over it as shown = 0.8*asked + 51, measured
        // on all three channels. Check what the user actually reads, and check it against a doubled
        // blend too so a different Windows build cannot silently break it.
        System.out.println("\n-- panel toggle, checked: white text on what Windows actually paints --");
        RGB toggle = dark.get(PRE + "toggle.checked.background");
        if (toggle == null) {
            report("toggle.checked.background", "MISSING", false);
        } else {
            for (double factor : new double[]{0.0, 0.2, 0.4}) {
                RGB shown = new RGB(blend(toggle.r(), factor), blend(toggle.g(), factor),
                    blend(toggle.b(), factor));
                double whiteOnShown = ratio(new RGB(255, 255, 255), shown);
                report(String.format("blend %.1f -> shown %-9s", factor, shown),
                    String.format("%5.2f:1", whiteOnShown), whiteOnShown >= AA);
            }
        }

        // The panel's text hierarchy has to read the same way round as it does in the light theme,
        // where value is the most prominent and placeholder the least. Lightening each colour on
        // its own is exactly how that ordering gets inverted by accident.
        System.out.println("\n-- panel text hierarchy: value > field > operator > placeholder --");
        double[] c = {
            ratio(dark.get(PRE + "filter.value.foreground"), panelBg),
            ratio(dark.get(PRE + "filter.field.foreground"), panelBg),
            ratio(dark.get(PRE + "filter.operator.foreground"), panelBg),
            ratio(dark.get(PRE + "filter.placeholder.foreground"), panelBg)};
        boolean ordered = c[0] > c[1] && c[1] > c[2] && c[2] > c[3];
        report(String.format("value %.2f > field %.2f > operator %.2f > placeholder %.2f",
            c[0], c[1], c[2], c[3]), "", ordered);

        if (failures.isEmpty()) {
            System.out.println("\nOK: dark palette passes every threshold.");
        } else {
            System.out.println("\n" + failures.size() + " problem(s):");
            failures.forEach(f -> System.out.println("  " + f));
            System.exit(1);
        }
    }

    private static RGB require(Map<String, RGB> m, String key, String what) {
        RGB v = m.get(key);
        if (v == null) {
            System.out.println("FAIL: missing " + key + " (" + what + ")");
            System.exit(2);
        }
        return v;
    }

    private static void contrast(String label, RGB fg, RGB bg, double min) {
        if (fg == null) {
            report(label, "MISSING", false);
            return;
        }
        double r = ratio(fg, bg);
        report(String.format("%-32s %-9s", label, fg), String.format("%5.2f:1", r), r >= min);
    }

    private static void distinct(String label, RGB a, RGB b, double minDe) {
        if (a == null) {
            report(label, "MISSING", false);
            return;
        }
        double d = deltaE(a, b);
        report(String.format("%-32s %-9s", label, a), String.format("dE=%5.1f", d), d >= minDe);
    }

    private static void report(String label, String value, boolean ok) {
        System.out.printf("  %s %s  %s%n", label, value, ok ? "ok" : "FAIL");
        if (!ok) {
            failures.add((label + " " + value).trim());
        }
    }

    private static Map<String, RGB> parsePrefs(String css) {
        // Both files carry their values as 'some.pref.id=r,g,b' inside IEclipsePreferences blocks.
        var out = new LinkedHashMap<String, RGB>();
        Matcher m = Pattern.compile("'([A-Za-z0-9_.\\-]+)=(\\d{1,3}),(\\d{1,3}),(\\d{1,3})'")
            .matcher(css);
        while (m.find()) {
            out.put(m.group(1), new RGB(
                Integer.parseInt(m.group(2)),
                Integer.parseInt(m.group(3)),
                Integer.parseInt(m.group(4))));
        }
        return out;
    }

    private static int blend(int channel, double factor) {
        return (int) Math.round(channel + factor * (255 - channel));
    }

    private static double lin(int c) {
        double v = c / 255.0;
        return v <= 0.03928 ? v / 12.92 : Math.pow((v + 0.055) / 1.055, 2.4);
    }

    private static double luminance(RGB c) {
        return 0.2126 * lin(c.r()) + 0.7152 * lin(c.g()) + 0.0722 * lin(c.b());
    }

    private static double ratio(RGB a, RGB b) {
        double la = luminance(a);
        double lb = luminance(b);
        return (Math.max(la, lb) + 0.05) / (Math.min(la, lb) + 0.05);
    }

    private static double[] lab(RGB c) {
        double r = lin(c.r());
        double g = lin(c.g());
        double b = lin(c.b());
        double x = (r * 0.4124 + g * 0.3576 + b * 0.1805) / 0.95047;
        double y = r * 0.2126 + g * 0.7152 + b * 0.0722;
        double z = (r * 0.0193 + g * 0.1192 + b * 0.9505) / 1.08883;
        double fx = f(x);
        double fy = f(y);
        double fz = f(z);
        return new double[]{116 * fy - 16, 500 * (fx - fy), 200 * (fy - fz)};
    }

    private static double f(double t) {
        return t > 0.008856 ? Math.cbrt(t) : (7.787 * t + 16.0 / 116.0);
    }

    private static double deltaE(RGB a, RGB b) {
        double[] la = lab(a);
        double[] lb = lab(b);
        return Math.sqrt(Math.pow(la[0] - lb[0], 2)
            + Math.pow(la[1] - lb[1], 2)
            + Math.pow(la[2] - lb[2], 2));
    }
}
