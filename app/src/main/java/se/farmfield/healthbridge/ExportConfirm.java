package se.farmfield.healthbridge;

import android.app.Activity;
import android.app.AlertDialog;
import android.net.Uri;

/**
 * Explicit confirmation before an existing spreadsheet is replaced. The
 * workbook is rewritten completely on every sync, so unrelated or older data
 * in a previously selected file would be lost.
 */
final class ExportConfirm {
    private ExportConfirm() {}

    static void confirmReplace(Activity activity, Uri uri, Runnable onReplace, Runnable onCreateNew) {
        ExportFile.Existing info = ExportFile.inspect(activity, uri);
        String name = info.name();
        String message = info.healthBridgeWorkbook()
                ? "\u201c" + name + "\u201d looks like a Health Bridge workbook. Sync rewrites the whole workbook each time: "
                    + "all sheets and any dates or edits not present in this app's local history will be replaced. This cannot be undone."
                : "\u201c" + name + "\u201d will be replaced completely with a new Health Bridge workbook. "
                    + "All existing sheets and contents will be lost. This cannot be undone.";
        message += "\n\nChoose \u201cCreate new file\u201d to keep this file and save a new Health Bridge.xlsx instead.";
        AlertDialog dialog = new AlertDialog.Builder(activity, R.style.HealthDialog)
                .setTitle("Replace this file?")
                .setMessage(message)
                .setPositiveButton("Replace file", (d, which) -> onReplace.run())
                .setNeutralButton("Create new file", (d, which) -> onCreateNew.run())
                .setNegativeButton("Cancel", null)
                .create();
        dialog.show();
        BridgeUi.styleDialog(dialog);
    }
}
