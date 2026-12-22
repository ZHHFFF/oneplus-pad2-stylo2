package io.github.ardyln.stylo2.helper;

public class IdentityTest {
    public static void main(String[] args) {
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
