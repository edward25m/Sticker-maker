package com.edward.stickermaker;

import android.app.Activity;
import android.content.ClipData;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Parcelable;

import java.util.ArrayList;

/** Receives "Share > Sticker Maker" from other apps. One file opens the editor; several are imported at once. */
public class ShareActivity extends Activity {
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        Intent in = getIntent();
        ArrayList<Uri> uris = new ArrayList<>();
        if (Intent.ACTION_SEND.equals(in.getAction())) {
            Uri u = in.getParcelableExtra(Intent.EXTRA_STREAM);
            if (u != null) uris.add(u);
        } else if (Intent.ACTION_SEND_MULTIPLE.equals(in.getAction())) {
            ArrayList<Parcelable> list = in.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
            if (list != null) for (Parcelable p : list) if (p instanceof Uri) uris.add((Uri) p);
        }
        if (uris.isEmpty() && in.getClipData() != null)
            for (int i = 0; i < in.getClipData().getItemCount(); i++) if (in.getClipData().getItemAt(i).getUri() != null) uris.add(in.getClipData().getItemAt(i).getUri());
        if (uris.isEmpty()) { Ui.toast(this, "Nothing to import."); finish(); return; }

        ClipData clip = ClipData.newRawUri("shared", uris.get(0));
        for (int i = 1; i < uris.size(); i++) clip.addItem(new ClipData.Item(uris.get(i)));
        Intent home = new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (uris.size() == 1) {
            startActivity(home);
            Intent e = new Intent(this, EditorActivity.class).putExtra(EditorActivity.EXTRA_URI, uris.get(0));
            e.setClipData(clip);
            e.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(e);
        } else {
            home.putParcelableArrayListExtra(MainActivity.EXTRA_IMPORT, uris);
            home.setClipData(clip);
            home.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(home);
        }
        finish();
    }
}
