package io.github.ardyln.stylo2.helper;

final class PenIdentity {
    static boolean matches(String name, String role, int bus, int vendor, int product, int version) {
        if (bus != 5 || vendor != 0x22d9 || product != 0x386a || !(role.equals("Mouse") || role.equals("Keyboard"))) return false;
        return name.equals("OnePlus Stylo 2 " + role) ||
            (name.equals("OPPO Pencil 2 Pro " + role) &&
             version == 0x0101);
    }
}
