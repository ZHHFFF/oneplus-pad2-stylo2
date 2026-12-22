package io.github.ardyln.stylo2.helper;

public class IdentityTest {
    private static String node(String role, int num) {
        return "I: Bus=0005 Vendor=22d9 Product=386a Version=0101\n" +
            "N: Name=\"OPPO Pencil 2 Pro " + role + "\"\n" +
            "S: Sysfs=/devices/virtual/misc/uhid/0005:22D9:386A.000A/input/input" + num + "\n" +
            "U: Uniq=never-forward-this\nH: Handlers=kbd event" + num + " \n\n";
    }

    private static String parse(String text) throws Exception {
        return PenNodes.snapshot(new java.io.BufferedReader(new java.io.StringReader(text)));
    }

    public static void main(String[] args) throws Exception {
        String mouse = node("Mouse", 21), keys = node("Keyboard", 22);
        String both = mouse + keys;
        assert parse(both).equals("OK:1:1:21:22");
        assert parse(mouse).equals("COUNT:1:0");
        assert parse(keys).equals("COUNT:0:1");
        assert parse(both + mouse).equals("COUNT:2:1");
        assert parse(mouse + keys.replace("000A", "000B")).startsWith("PAIR:");
        assert parse(mouse + keys.replace("event22", "event21")).startsWith("PAIR:");
        assert parse(mouse + keys.replace("event22", "led")).startsWith("EVENT:");
        assert parse(mouse + keys.replace("0005:22D9:386A.000A/input/", "")).startsWith("PATH:");
        assert parse(mouse + keys.replace("386a", "3869")).startsWith("ID:");
        assert parse(mouse + keys.replace("0005", "0019")).startsWith("ID:");
        assert parse(mouse + keys.replace("0101", "0102")).startsWith("ID:");
        String physical = keys.replace("OPPO Pencil 2 Pro", "OPPO Pad 3 Pro")
            .replace("0005", "0019").replace("386a", "3869");
        assert parse(mouse + physical).equals("COUNT:1:0");
        assert parse(both + physical + keys.replace("OPPO Pencil 2 Pro Keyboard", "Stylo 2 keys"))
            .equals("OK:1:1:21:22");
        System.out.println("Kernel pair, duplicate, missing, mismatched and virtual nodes OK");
        for (String role : new String[]{"Mouse", "Keyboard"}) {
            String name = "OPPO Pencil 2 Pro " + role;
            assert PenIdentity.matches(name, role, 5, 0x22d9, 0x386a, 0x101);
            assert PenIdentity.matches("OnePlus Stylo 2 " + role, role, 5, 0x22d9, 0x386a, 3);
            assert !PenIdentity.matches(name, role, 5, 0x22d9, 0x3869, 0x101);
            assert !PenIdentity.matches(name, role, 5, 0x22d9, 0x386a, 0x10);
            assert !PenIdentity.matches(name, role, 5, 1, 0x386a, 0x101);
            assert !PenIdentity.matches(name, role, 0x19, 0x22d9, 0x386a, 0x101);
            for (String other : new String[]{"OPPO Pad 3 Pro Keyboard", "pogo_touchpad",
                    "Stylo 2 click", "Stylo 2 buttons", "Stylo 2 keys"}) {
                assert !PenIdentity.matches(other, role, 5, 0x22d9, 0x386a, 0x101);
            }
        }
        System.out.println("HID identity OK");
    }
}
