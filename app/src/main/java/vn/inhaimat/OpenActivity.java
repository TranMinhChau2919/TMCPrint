package vn.inhaimat;

import android.app.Activity;
import android.content.ClipData;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;

import java.util.ArrayList;
import java.util.List;

/**
 * Cửa nhận file từ app khác, không có giao diện. Chuyển file sang màn hình chính bằng đúng kiểu
 * yêu cầu của icon app, để luôn chỉ có một màn hình chính và bấm icon không làm mất việc đang làm.
 */
public class OpenActivity extends Activity {
    static final String OPEN = "open";

    @Override
    @SuppressWarnings("deprecation")
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        Intent in = getIntent();
        List<Uri> uris = new ArrayList<>();
        if (Intent.ACTION_SEND_MULTIPLE.equals(in.getAction())) {
            ArrayList<Uri> many = in.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
            if (many != null) uris.addAll(many);
        } else if (Intent.ACTION_SEND.equals(in.getAction())) {
            Uri one = in.getParcelableExtra(Intent.EXTRA_STREAM);
            if (one != null) uris.add(one);
        } else if (in.getData() != null) {
            uris.add(in.getData());
        }
        Intent out = main(this);
        if (!uris.isEmpty()) {
            ClipData clip = ClipData.newRawUri("", uris.get(0));
            for (int i = 1; i < uris.size(); i++) clip.addItem(new ClipData.Item(uris.get(i)));
            out.setClipData(clip);
            out.putExtra(OPEN, true);
            out.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        }
        startActivity(out);
        finish();
    }

    static Intent main(android.content.Context c) {
        return new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setClass(c, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
    }
}
