package ru.readex.reader;

import android.app.Activity;
import android.content.ClipData;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;

public final class BookOpenActivity extends Activity {
    private static final String BOOK_TYPE="external-book-type";
    private static final int URI_GRANTS=Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        |Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION;

    @Override protected void onCreate(Bundle state){
        super.onCreate(state);
        Intent incoming=getIntent();
        Uri uri=incoming.getData();
        if(Intent.ACTION_VIEW.equals(incoming.getAction())&&isBookUri(uri)){
            // Use the launcher identity for the task, even when it first opens from a file manager.
            Intent library=new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                .setComponent(LauncherIcon.current(this).component(this)).putExtra(BOOK_TYPE,incoming.getType())
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_ACTIVITY_CLEAR_TOP|Intent.FLAG_ACTIVITY_SINGLE_TOP
                    |(incoming.getFlags()&URI_GRANTS));
            library.setClipData(ClipData.newRawUri(null,uri));
            startActivity(library);
        }
        finish();
    }

    static Intent bookIntent(Intent incoming){
        if(Intent.ACTION_VIEW.equals(incoming.getAction()))return incoming;
        if(!incoming.hasExtra(BOOK_TYPE)||incoming.getClipData()==null)return null;
        Uri uri=incoming.getClipData().getItemAt(0).getUri();
        if(!isBookUri(uri))return null;
        return new Intent(Intent.ACTION_VIEW).setDataAndType(uri,incoming.getStringExtra(BOOK_TYPE))
            .setFlags(incoming.getFlags()&URI_GRANTS);
    }

    private static boolean isBookUri(Uri uri){
        return uri!=null&&("content".equals(uri.getScheme())||"file".equals(uri.getScheme()));
    }
}
