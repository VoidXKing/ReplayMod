package dev.voidx.straferrec.gui;

import dev.voidx.straferrec.Gallery;
import dev.voidx.straferrec.Library;
import dev.voidx.straferrec.Settings;
import dev.voidx.straferrec.StraferRecClient;
import dev.voidx.straferrec.engine.Jpeg;
import dev.voidx.straferrec.engine.Mp4Export;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

final class ExportJob {
    static volatile ExportJob current;

    /** The work itself; it reports through the job. */
    interface Work {
        void run(ExportJob job) throws IOException, InterruptedException;
    }

    final Library.Clip out;
    final long started = System.currentTimeMillis();
    volatile Thread thread;
    volatile int percent;
    volatile boolean done;
    volatile String error;
    /** Shown when done. */
    volatile String note = "It is in your video list.";
    /** The MP4 that was made, once it exists. */
    volatile Path mp4;

    private ExportJob(Library.Clip out) {
        this.out = out;
    }

    boolean running() {
        return !done && error == null;
    }

    static ExportJob start(Library.Clip out, Work work) {
        ExportJob job = new ExportJob(out);
        Thread thread = new Thread(() -> {
            try {
                work.run(job);
                job.done = true;
            } catch (InterruptedException e) {
                job.error = "Cancelled";
            } catch (IOException | RuntimeException e) {
                StraferRecClient.LOG.error("Export failed", e);
                job.error = e.getMessage() == null ? "See latest.log" : e.getMessage();
            } catch (OutOfMemoryError e) {
                job.error = "Not enough memory: choose a smaller size";
            }
        }, "strafer-rec-export");
        thread.setPriority(Thread.NORM_PRIORITY - 2);
        job.thread = thread;
        current = job;
        thread.start();
        return job;
    }

    /** Makes the MP4 of a video and puts it in the gallery; progress fills from..100. */
    void toGallery(int from) throws IOException, InterruptedException {
        Settings settings = StraferRecClient.settings;
        int cores = Runtime.getRuntime().availableProcessors();
        int threads = Settings.phone() ? (cores >= 4 ? 2 : 1) : Math.max(1, Math.min(4, cores - 2));
        Library.folders();
        Path temporary = Library.WORK.resolve("gallery.mp4");
        try {
            Mp4Export.run(out.video(), temporary, settings.galleryLimit ? 60 : 0, settings.quality, threads,
                    () -> new Mp4Export.Decoder() {
                        private final Jpeg jpeg = new Jpeg();
                        private Jpeg.Picture picture;

                        @Override
                        public int[] decode(byte[] data) throws IOException {
                            picture = jpeg.decode(data, picture);
                            return picture.pixels;
                        }

                        @Override
                        public void close() {
                            jpeg.close();
                        }
                    }, p -> percent = from + p * (100 - from) / 100);
            mp4 = Gallery.publish(temporary, out.id);
            note = Gallery.describe(mp4);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }
}
