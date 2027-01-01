package dev.voidx.straferrec.gui;

import dev.voidx.straferrec.Library;

/** The export that is running. It carries on when the loading screen is closed. */
final class ExportJob {
    static volatile ExportJob current;

    final Library.Clip out;
    final long started = System.currentTimeMillis();
    volatile Thread thread;
    volatile int percent;
    volatile boolean done;
    volatile String error;

    ExportJob(Library.Clip out) {
        this.out = out;
    }

    boolean running() {
        return !done && error == null;
    }
}
