package se.farmfield.healthbridge;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.net.Uri;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Explicit confirmation before an existing spreadsheet is replaced. The
 * workbook inspection runs on a background thread; the dialog is shown on the
 * UI thread only after inspection finishes.
 */
final class ExportConfirm {
    private static final ExecutorService INSPECTION = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "health-export-inspect");
        thread.setDaemon(true);
        return thread;
    });

    private ExportConfirm() {}

    static void confirmReplace(Activity activity, Uri uri, Runnable onReplace, Runnable onCreateNew) {
        Context app = activity.getApplicationContext();
        INSPECTION.execute(() -> {
            ExportFile.Existing info = ExportFile.inspect(app, uri);
            activity.runOnUiThread(() -> {
                if (activity.isFinishing() || activity.isDestroyed()) return;
                show(activity, info, onReplace, onCreateNew);
            });
        });
    }

    static String message(ExportFile.Existing info) {
        String name = info.name();
        String message = info.healthBridgeWorkbook()
                ? "\u201c" + name + "\u201d looks like a Health Bridge workbook. Sync rewrites the whole workbook each time: "
                    + "all sheets and any dates or edits not present in this app's local history will be replaced. This cannot be undone."
                : "\u201c" + name + "\u201d will be replaced completely with a new Health Bridge workbook. "
                    + "All existing sheets and contents will be lost. This cannot be undone.";
        return message + "\n\nChoose \u201cCreate new file\u201d to keep this file and save a new Health Bridge.xlsx instead.";
    }

    private static void show(Activity activity, ExportFile.Existing info, Runnable onReplace, Runnable onCreateNew) {
        AlertDialog dialog = new AlertDialog.Builder(activity, R.style.HealthDialog)
                .setTitle("Replace this file?")
                .setMessage(message(info))
                .setPositiveButton("Replace file", (d, which) -> onReplace.run())
                .setNeutralButton("Create new file", (d, which) -> onCreateNew.run())
                .setNegativeButton("Cancel", null)
                .create();
        dialog.show();
        BridgeUi.styleDialog(dialog);
    }
}
