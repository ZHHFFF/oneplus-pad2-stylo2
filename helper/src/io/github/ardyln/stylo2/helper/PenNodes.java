package io.github.ardyln.stylo2.helper;

import java.io.*;
import java.util.regex.*;

// Parse only I/N/S/H fields. Never forward names, sysfs paths, Phys or Uniq.
final class PenNodes {
    private static final Pattern IDS = Pattern.compile(
        "(?i)I: Bus=0005 Vendor=22d9 Product=386a Version=0101");
    private static final Pattern PATH = Pattern.compile(
        "(?i)S: Sysfs=(/devices/[^\\s]*/0005:22d9:386a\\.[0-9a-f]+)/input/input([0-9]{1,9})");
    private static final Pattern EVENT = Pattern.compile("(?:^| )event([0-9]{1,9})(?: |$)");
    private final int[] counts = new int[2];
    private final String[] parents = new String[2], inputs = new String[2], events = new String[2];
    private String error;

    private void add(String ids, String name, String sys, String handlers) {
        int role = "N: Name=\"OPPO Pencil 2 Pro Mouse\"".equals(name) ? 0 :
            "N: Name=\"OPPO Pencil 2 Pro Keyboard\"".equals(name) ? 1 : -1;
        if (role < 0) return;
        if (!IDS.matcher(ids).matches()) { error = "ID"; return; }
        Matcher path = PATH.matcher(sys);
        if (!path.matches()) { error = "PATH"; return; }
        Matcher event = EVENT.matcher(handlers);
        if (!event.find()) { error = "EVENT"; return; }
        counts[role]++;
        parents[role] = path.group(1);
        inputs[role] = path.group(2);
        events[role] = event.group(1);
    }

    static String snapshot(BufferedReader reader) throws IOException {
        PenNodes nodes = new PenNodes();
        String ids = "", name = "", sys = "", handlers = "";
        String line;
        while ((line = reader.readLine()) != null) {
            if (line.isEmpty() || line.startsWith("I: ")) {
                nodes.add(ids, name, sys, handlers);
                ids = line;
                name = sys = handlers = "";
            } else if (line.startsWith("N: ")) name = line;
            else if (line.startsWith("S: ")) sys = line;
            else if (line.startsWith("H: Handlers=")) handlers = line.substring(12);
        }
        nodes.add(ids, name, sys, handlers);
        return nodes.result();
    }

    private String result() {
        int m = counts[0], k = counts[1];
        String count = ":" + Math.min(9, m) + ":" + Math.min(9, k);
        if (error != null) return error + count;
        if (m != 1 || k != 1) return "COUNT" + count;
        if (!parents[0].equals(parents[1]) || inputs[0].equals(inputs[1]) || events[0].equals(events[1]))
            return "PAIR" + count;
        return "OK" + count + ":" + inputs[0] + ":" + inputs[1];
    }

    static String sample() {
        try (BufferedReader reader = new BufferedReader(new FileReader("/proc/bus/input/devices"))) {
            return snapshot(reader);
        } catch (IOException | SecurityException ignored) {
            return "IO:0:0";
        }
    }
}
