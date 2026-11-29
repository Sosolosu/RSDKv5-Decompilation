package org.rems.rsdkv5;

import static android.os.Build.VERSION.SDK_INT;

import java.io.FileDescriptor;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.OutputStream;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.EmptyStackException;
import java.util.HashMap;
import java.util.List;
import java.util.Stack;

import com.google.androidgamesdk.GameActivity;

import android.content.ContentProviderClient;
import android.content.ContentResolver;
import android.content.res.AssetFileDescriptor;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;
import android.util.Log;
import android.view.MotionEvent;
import android.view.SurfaceHolder;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.RelativeLayout;

import androidx.annotation.NonNull;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import androidx.documentfile.provider.DocumentFile;

public class RSDK extends GameActivity {
    static {
        // https://developer.android.com/ndk/guides/cpp-support#shared_runtimes
        System.loadLibrary("c++_shared");
        System.loadLibrary("RetroEngine");
    }

    private static Uri basePath = null;
    private static OutputStream log = null;
    private static String pathString = null;

    private static ContentProviderClient cpc = null;

    private LoadingIcon loadingIcon;
    private TouchControlsView controlsView;

    public int pixWidth;
    public int pixHeight;

    public void setPixSize(int width, int height) {
        pixWidth = width;
        pixHeight = height;
    }

    private void hideSystemUI() {

        if (SDK_INT >= Build.VERSION_CODES.P) {
            getWindow()
                    .getAttributes().layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        }

        View decorView = getWindow().getDecorView();
        WindowInsetsControllerCompat controller = new WindowInsetsControllerCompat(getWindow(),
                decorView);
        controller.hide(WindowInsetsCompat.Type.systemBars());
        controller.hide(WindowInsetsCompat.Type.displayCutout());
        controller.setSystemBarsBehavior(
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        if (basePath == null) {
            if (getIntent().getData() != null) {
                basePath = getIntent().getData();
            } else
                basePath = Launcher.refreshStore();

            if (basePath == null) {
                Log.e("RSDKv5-J", "Base path file not found; game cannot be started standalone.");
                setResult(RESULT_CANCELED);
                finishActivity(RESULT_CANCELED);
            }
        }

        pathString = DocumentFile.fromTreeUri(getApplicationContext(), basePath).getUri().getEncodedPath()
                + Uri.encode("/");


        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        hideSystemUI();
        getWindow().setFlags(WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        cpc = getContentResolver().acquireContentProviderClient(basePath.getAuthority());

        try {
            ParcelFileDescriptor.adoptFd(getFD("log.txt".getBytes(), (byte)'a')).close();
        } catch (IOException e) {
            e.printStackTrace();
        }

        try {
            DocumentFile docfile = DocumentFile.fromTreeUri(this, basePath).findFile("log.txt");
            Uri uri = docfile.getUri();

            if (log == null)
                log = getContentResolver().openOutputStream(uri, "wa");
        } catch (FileNotFoundException e) {
            e.printStackTrace();
        }

        loadingIcon = new LoadingIcon(this, this);

        // on-screen gamepad; the engine shows it (setVirtualControlsVisible) only while no physical controller is connected
        controlsView = new TouchControlsView(this);
        controlsView.setVisibility(View.GONE);
        super.onCreate(savedInstanceState);
    }

    @Override
    protected void onCreateSurfaceView() {
        this.mSurfaceView = new GameActivity.InputEnabledSurfaceView(this);
        FrameLayout frameLayout = new FrameLayout(this);
        this.contentViewId = ViewCompat.generateViewId();
        frameLayout.setId(this.contentViewId);
        frameLayout.addView(this.mSurfaceView);
        frameLayout.addView(controlsView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        frameLayout.addView(loadingIcon);
        this.setContentView(frameLayout);
        frameLayout.requestFocus();
        this.mSurfaceView.getHolder().addCallback(this);
        ViewCompat.setOnApplyWindowInsetsListener(this.mSurfaceView, this);
    }

    @Override
    protected void onDestroy() {
        setResult(RESULT_OK);
        try {
            log.close();
        } catch (Exception e) {
        }
        finishActivity(RESULT_OK);
        cpc.close();
        super.onDestroy();
    }

    @Override
    protected void onResume() {
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        hideSystemUI();
        super.onResume();
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        // this is mostly stolen from sdl LOL
        // this func survives android v3 because it's just easier to handle
        final int pointerCount = event.getPointerCount();
        int action = event.getActionMasked();
        int i = -1;

        // pointers that started on the on-screen controls are handled there and never reach the engine's touch input
        final long consumed = controlsView != null ? controlsView.process(event) : 0;

        switch (action) {
            case MotionEvent.ACTION_MOVE:
                for (i = 0; i < pointerCount; i++) {
                    int finger = event.getPointerId(i);
                    if (isConsumed(consumed, finger))
                        continue;
                    float x = event.getX(i) / mSurfaceView.getWidth();
                    float y = event.getY(i) / mSurfaceView.getHeight();

                    nativeOnTouch(finger, action, x, y);
                }
                break;

            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_DOWN:
                // Primary pointer up/down, the index is always zero
                i = 0;
                /* fallthrough */
            case MotionEvent.ACTION_POINTER_UP:
            case MotionEvent.ACTION_POINTER_DOWN: {
                // Non primary pointer up/down
                if (i == -1) {
                    i = event.getActionIndex();
                }

                int finger = event.getPointerId(i);
                if (isConsumed(consumed, finger))
                    break;
                float x = event.getX(i) / mSurfaceView.getWidth();
                float y = event.getY(i) / mSurfaceView.getHeight();

                nativeOnTouch(finger, action, x, y);
            }
                break;

            case MotionEvent.ACTION_CANCEL:
                for (i = 0; i < pointerCount; i++) {
                    int finger = event.getPointerId(i);
                    if (isConsumed(consumed, finger))
                        continue;
                    float x = event.getX(i) / mSurfaceView.getWidth();
                    float y = event.getY(i) / mSurfaceView.getHeight();

                    nativeOnTouch(finger, MotionEvent.ACTION_UP, x, y);
                }
                break;

            default:
                break;
        }

        return true;
    }

    private static boolean isConsumed(long consumed, int pointerId) {
        return pointerId >= 0 && pointerId < 64 && ((consumed >> pointerId) & 1L) != 0;
    }

    @Override
    protected void onPause() {
        // don't leave a button stuck down if the app goes to the background mid-touch
        if (controlsView != null)
            controlsView.reset();
        super.onPause();
    }

    // called from the engine (androidHelpers.cpp) when the on-screen pad is registered/removed
    public void setVirtualControlsVisible(final boolean visible) {
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                if (controlsView != null)
                    controlsView.setVisibility(visible ? View.VISIBLE : View.GONE);
            }
        });
    }

    public void setLoadingIcon(byte[] waitSpinner) throws IOException {
        loadingIcon.loadAnimationFiles(waitSpinner);
    }

    // public static native LoadingIcon.ImageInfo nativeLoadSheet(String image);

    public static native byte[] nativeLoadFile(String file);
    public static native void nativeOnTouch(int fingerID, int action, float x, float y);
    public static native void nativeSetVirtualInput(int mask);

    public int getFD(byte[] file, byte mode) {
        String filepath = new String(file);
        String useMode;
        // long start = System.nanoTime();
        switch (mode) {
            case 'a':
                useMode = "wa";
                break;
            case 'r':
                useMode = "r";
                break;
            default:
                useMode = "w";
                break;
        }
        try {
            Uri uri = basePath.buildUpon().encodedPath(pathString + Uri.encode(filepath)).build();

            AssetFileDescriptor jFd = cpc.openAssetFile(uri, useMode);
            int fd = jFd.getParcelFileDescriptor().dup().detachFd();
            jFd.close();
            // Log.d("RSDKv5-J", Long.toString(System.nanoTime() - start));
            return fd;
        } catch (Exception e) {
            try {
                if (!useMode.equals("r")) {
                    if (Launcher.instance == null) {
                        Log.w("RSDKv5-J",
                                String.format("Cannot create file %s; game opened without launcher", filepath));
                        return 0;
                    }
                    Uri uri = Launcher.instance.createFile(filepath);
                    ParcelFileDescriptor parcel = getContentResolver().openFileDescriptor(uri, useMode);
                    int fd = parcel.dup().detachFd();
                    parcel.close();
                    // Log.d("RSDKv5-J", Long.toString(System.nanoTime() - start));
                    return fd;
                }
            } catch (Exception ex) {
                ex.printStackTrace();
            }
        }
        return 0;
    }

    public void writeLog(byte[] array, int as) {
        Log.println(as, "RSDKv5", new String(array));
        try {
            log.write(array);
            // log.write('\n');
            log.flush();
        } catch (Exception e) {
        }
    }

    public boolean fsExists(byte[] path) {
        Uri uri = basePath.buildUpon().encodedPath(pathString + Uri.encode(new String(path))).build();
        return DocumentFile.fromSingleUri(getApplicationContext(), uri).exists();
    }

    public boolean fsIsDir(byte[] path) {
        Uri uri = basePath.buildUpon().encodedPath(pathString + Uri.encode(new String(path))).build();
        return DocumentFile.fromSingleUri(getApplicationContext(), uri).isDirectory();
    }

    public String[] fsDirIter(byte[] path) {
        Uri uri = basePath.buildUpon().encodedPath(pathString + Uri.encode(new String(path))).build();
        DocumentFile dir = DocumentFile.fromTreeUri(getApplicationContext(), uri);
        if (dir.isFile())
            return new String[0];
        List<String> out = new ArrayList<String>();
        for (DocumentFile file : dir.listFiles()) {
            if (file.isDirectory())
                out.add(new String(path) + "/" + file.getName());
        }
        return out.toArray(new String[0]);
    }


    static class RecursiveIterator {
        static HashMap<byte[], RecursiveIterator> iterators = new HashMap<>();

        String path;
        Stack<Cursor> docs = new Stack<>();
        Uri base;
        ContentResolver resolver;

        public RecursiveIterator(@NonNull ContentResolver resolver, String path, Uri uri) {
            this.path = path;
            base = uri;
            this.resolver = resolver;
            this.docs.add(resolver.query(
                    DocumentsContract.buildChildDocumentsUriUsingTree(base,
                            DocumentsContract.getDocumentId(base)
                    ), new String[]{
                            Document.COLUMN_DOCUMENT_ID,
                            Document.COLUMN_MIME_TYPE
                    }, null, null, null));
        }

        public static RecursiveIterator get(ContentResolver resolver, byte[] path, Uri uri) {
            if (iterators.get(path) != null)
                return iterators.get(path);
            RecursiveIterator iter = new RecursiveIterator(resolver, new String(path), uri);
            iterators.put(path, iter);
            return iter;
        }

        public String next() {
            Cursor c = null;
            try {
                c = docs.peek();
                if (!c.moveToNext()) throw new NullPointerException();
                Uri uri = DocumentsContract.buildDocumentUriUsingTree(base, c.getString(0));
                if (c.getString(1).equals(Document.MIME_TYPE_DIR)) {
                    docs.push(resolver.query(
                            DocumentsContract.buildChildDocumentsUriUsingTree(
                                    uri, DocumentsContract.getDocumentId(uri)
                            ), new String[]{
                                    Document.COLUMN_DOCUMENT_ID,
                                    Document.COLUMN_MIME_TYPE
                            }, null, null, null));
                    return next();
                }
                String seg = uri.getLastPathSegment();
                return seg.substring(seg.indexOf(path));
            } catch (EmptyStackException e) {
                iterators.remove(path.getBytes());
                return null;
            } catch (Exception e) {
                c.close();
                docs.pop();
                return next();
            }
        }
    }

    public String fsRecurseIter(byte[] path) {
        Uri uri = basePath.buildUpon().encodedPath(pathString + Uri.encode(new String(path))).build();
        RecursiveIterator iter = RecursiveIterator.get(getContentResolver(), path, uri);
        return iter.next();
    }

    public void showLoadingIcon() {
        loadingIcon.show();
    }

    public void hideLoadingIcon() {
        loadingIcon.hide();
    }
}
