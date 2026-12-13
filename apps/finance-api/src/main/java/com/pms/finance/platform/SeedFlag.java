package com.pms.finance.platform;

/** Set while demo data is being generated: listeners skip expensive work (PDFs) that is done on demand later. */
public final class SeedFlag {

    private static volatile boolean active;

    private SeedFlag() {
    }

    public static boolean active() {
        return active;
    }

    public static void set(boolean value) {
        active = value;
    }
}
