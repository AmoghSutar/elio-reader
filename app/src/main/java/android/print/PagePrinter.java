package android.print;

import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.ParcelFileDescriptor;

import java.io.File;

/**
 * Prints the first page of a document straight into a PDF file, without Android's print window.
 * It has to live in this package, because the two callbacks can only be made from here.
 */
public final class PagePrinter {
    public interface Done { void done(String problem); }

    private PagePrinter() { }

    public static void print(PrintDocumentAdapter adapter, PrintAttributes attributes, File to, Done done) {
        final ParcelFileDescriptor out;
        try {
            out = ParcelFileDescriptor.open(to, ParcelFileDescriptor.MODE_CREATE | ParcelFileDescriptor.MODE_TRUNCATE | ParcelFileDescriptor.MODE_READ_WRITE);
        } catch (java.io.IOException e) {
            done.done(String.valueOf(e.getMessage()));
            return;
        }
        final boolean[] over = new boolean[1];
        final Done once = problem -> {
            if (over[0]) return;
            over[0] = true;
            try { out.close(); } catch (java.io.IOException ignored) { }
            adapter.onFinish();
            done.done(problem);
        };
        adapter.onStart();
        adapter.onLayout(null, attributes, new CancellationSignal(), new PrintDocumentAdapter.LayoutResultCallback() {
            @Override public void onLayoutFinished(PrintDocumentInfo info, boolean changed) {
                adapter.onWrite(new PageRange[] { new PageRange(0, 0) }, out, new CancellationSignal(), new PrintDocumentAdapter.WriteResultCallback() {
                    @Override public void onWriteFinished(PageRange[] pages) { once.done(null); }
                    @Override public void onWriteFailed(CharSequence error) { once.done("print: " + error); }
                    @Override public void onWriteCancelled() { once.done("print: stopped"); }
                });
            }
            @Override public void onLayoutFailed(CharSequence error) { once.done("layout: " + error); }
            @Override public void onLayoutCancelled() { once.done("layout: stopped"); }
        }, new Bundle());
    }
}
