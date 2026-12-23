// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.ImageDecoder;
import android.graphics.Matrix;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.util.DisplayMetrics;
import android.util.Log;
import android.view.Gravity;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.MediaController;
import android.widget.TextView;
import android.widget.Toast;
import android.widget.VideoView;

import androidx.exifinterface.media.ExifInterface;

import net.sourceforge.opencamera.lumiaui.VideoTrimActivity;

import java.io.IOException;
import java.io.InputStream;
import java.util.concurrent.FutureTask;

/** Opens the photo or recording selected by the viewfinder thumbnail. */
public final class LumiaMediaReviewActivity extends Activity {
    private static final String TAG = "LumiaMediaReview";
    private static final int OPEN_GALLERY = 1;
    private static final int TRIM = 2;
    private static final String VIDEO_POSITION = "video_position";

    private Uri source;
    private String mime;
    private FrameLayout stage;
    private TextView loadError;
    private VideoView video;
    private MediaController controller;
    private int videoPosition;
    private boolean prepared;
    private FutureTask<Void> photoLoad;

    @Override
    protected void onCreate(Bundle savedState) {
        super.onCreate(savedState);
        source = getIntent().getData();
        mime = LumiaReviewMedia.resolveMime(getIntent().getType(), null);
        if (source == null || mime == null) {
            finish();
            return;
        }
        boolean isVideo = mime.startsWith("video/");
        setTitle(isVideo ? R.string.lumia_review_video : R.string.lumia_review_photo);
        if (getActionBar() != null) {
            getActionBar().setDisplayHomeAsUpEnabled(true);
        }
        stage = new FrameLayout(this);
        stage.setBackgroundColor(Color.BLACK);
        LumiaSystemBars.pad(stage);
        setContentView(stage);
        if (isVideo) {
            videoPosition = savedState == null ? 0 : savedState.getInt(VIDEO_POSITION);
            createPlayer();
        } else {
            loadPhoto();
        }
    }

    private void createPlayer() {
        video = new VideoView(this);
        stage.addView(video, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));
        controller = new MediaController(this);
        video.setMediaController(controller);
        video.setOnPreparedListener(player -> {
            prepared = true;
            if (loadError != null) {
                loadError.setVisibility(View.GONE);
            }
            video.seekTo(Math.max(1, videoPosition));
            if (hasWindowFocus()) {
                controller.show();
            }
        });
        video.setOnErrorListener((player, what, extra) -> {
            prepared = false;
            controller.hide();
            showLoadError();
            return true;
        });
    }

    @Override
    protected void onStart() {
        super.onStart();
        if (video != null) {
            video.setVideoURI(source);
        }
    }

    @Override
    protected void onPause() {
        rememberPosition();
        if (prepared) {
            video.pause();
            controller.hide();
        }
        super.onPause();
    }

    @Override
    protected void onStop() {
        if (video != null) {
            video.stopPlayback();
            prepared = false;
        }
        super.onStop();
    }

    @Override
    protected void onSaveInstanceState(Bundle state) {
        rememberPosition();
        state.putInt(VIDEO_POSITION, videoPosition);
        super.onSaveInstanceState(state);
    }

    private void rememberPosition() {
        if (prepared) {
            videoPosition = video.getCurrentPosition();
        }
    }

    private void loadPhoto() {
        ImageView image = new ImageView(this);
        image.setScaleType(ImageView.ScaleType.FIT_CENTER);
        stage.addView(image, new FrameLayout.LayoutParams(-1, -1));
        DisplayMetrics metrics = getResources().getDisplayMetrics();
        int limit = Math.max(metrics.widthPixels, metrics.heightPixels);
        photoLoad = new FutureTask<>(() -> {
            try {
                Bitmap bitmap = decodePhoto(limit);
                runOnUiThread(() -> {
                    if (isDestroyed() || isFinishing()) {
                        return;
                    }
                    image.setImageBitmap(bitmap);
                });
            } catch (IOException | RuntimeException e) {
                Log.w(TAG, "Unable to open photo", e);
                runOnUiThread(this::showLoadError);
            }
            return null;
        });
        new Thread(photoLoad, "LumiaReviewPhoto").start();
    }

    private Bitmap decodePhoto(int limit) throws IOException {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            return ImageDecoder.decodeBitmap(ImageDecoder.createSource(getContentResolver(), source),
                    (decoder, info, ignored) -> {
                        int width = info.getSize().getWidth();
                        int height = info.getSize().getHeight();
                        int longestEdge = Math.max(width, height);
                        if (longestEdge > limit) {
                            float scale = (float) limit / longestEdge;
                            decoder.setTargetSize(Math.max(1, Math.round(width * scale)),
                                    Math.max(1, Math.round(height * scale)));
                        }
                    });
        }
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inJustDecodeBounds = true;
        try (InputStream stream = openPhoto()) {
            BitmapFactory.decodeStream(stream, null, options);
        }
        options.inJustDecodeBounds = false;
        options.inSampleSize = 1;
        while (Math.max(options.outWidth, options.outHeight) / (2 * options.inSampleSize) >= limit) {
            options.inSampleSize *= 2;
        }
        Bitmap bitmap;
        try (InputStream stream = openPhoto()) {
            bitmap = BitmapFactory.decodeStream(stream, null, options);
        }
        if (bitmap == null) {
            throw new IOException("Invalid image");
        }
        try (InputStream stream = openPhoto()) {
            ExifInterface exif = new ExifInterface(stream);
            Matrix transform = new Matrix();
            if (exif.isFlipped()) {
                transform.setScale(-1f, 1f);
            }
            transform.postRotate(exif.getRotationDegrees());
            if (!transform.isIdentity()) {
                return Bitmap.createBitmap(bitmap, 0, 0, bitmap.getWidth(), bitmap.getHeight(), transform, true);
            }
        } catch (IOException e) {
            Log.d(TAG, "Photo has no readable orientation", e);
        }
        return bitmap;
    }

    private InputStream openPhoto() throws IOException {
        InputStream stream = getContentResolver().openInputStream(source);
        if (stream == null) {
            throw new IOException("Missing image");
        }
        return stream;
    }

    private void showLoadError() {
        if (isDestroyed() || isFinishing()) {
            return;
        }
        if (loadError == null) {
            loadError = new TextView(this);
            loadError.setGravity(Gravity.CENTER);
            loadError.setText(R.string.lumia_review_open_failed);
            loadError.setBackgroundColor(Color.BLACK);
            stage.addView(loadError, new FrameLayout.LayoutParams(-1, -1));
        }
        loadError.setVisibility(View.VISIBLE);
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        if ("video/mp4".equals(mime)) {
            menu.add(Menu.NONE, TRIM, Menu.NONE, R.string.win_NLNokiaCameraCaptureTrimButtonText)
                    .setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM);
        }
        menu.add(Menu.NONE, OPEN_GALLERY, Menu.NONE, R.string.lumia_review_open_gallery);
        return true;
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        switch (item.getItemId()) {
            case android.R.id.home:
                finish();
                return true;
            case TRIM:
                startActivity(new Intent(this, VideoTrimActivity.class).setData(source)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
                return true;
            case OPEN_GALLERY:
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW).setDataAndType(source, mime)
                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
                } catch (ActivityNotFoundException | SecurityException e) {
                    Toast.makeText(this, R.string.no_gallery_app, Toast.LENGTH_SHORT).show();
                }
                return true;
            default:
                return super.onOptionsItemSelected(item);
        }
    }

    @Override
    protected void onDestroy() {
        if (photoLoad != null) {
            photoLoad.cancel(true);
        }
        super.onDestroy();
    }
}
