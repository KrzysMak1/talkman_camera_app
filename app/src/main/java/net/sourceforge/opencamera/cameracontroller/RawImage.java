package net.sourceforge.opencamera.cameracontroller;

import android.hardware.camera2.CaptureResult;
import android.hardware.camera2.DngCreator;
import android.media.Image;
import android.util.Log;

import net.sourceforge.opencamera.MyDebug;

import java.io.IOException;
import java.io.OutputStream;

/** Wrapper class to store DngCreator and Image.
 */
public class RawImage {
    private static final String TAG = "RawImage";

    private final DngCreator dngCreator;
    private final Image image;
    /** Lumia: capture metadata and camera of this RAW (Windows ARC processing). */
    public final android.hardware.camera2.CaptureResult captureResult;
    public final String cameraId;
    final android.media.ImageReader sourceReader;
    private volatile net.sourceforge.opencamera.LumiaPrimaryArcIdentity primaryLease;
    private volatile boolean closed;

    boolean isClosed() {
        return closed;
    }

    void attachPrimaryLease(net.sourceforge.opencamera.LumiaPrimaryArcIdentity exact) {
        primaryLease = exact;
    }

    public RawImage(DngCreator dngCreator, Image image) {
        this(dngCreator, image, null, null);
    }

    public RawImage(DngCreator dngCreator, Image image, android.hardware.camera2.CaptureResult captureResult, String cameraId) {
        this(dngCreator, image, captureResult, cameraId, null);
    }

    RawImage(DngCreator dngCreator, Image image, android.hardware.camera2.CaptureResult captureResult,
             String cameraId, android.media.ImageReader sourceReader) {
        this.dngCreator = dngCreator;
        this.image = image;
        this.captureResult = captureResult;
        this.cameraId = cameraId;
        this.sourceReader = sourceReader;
    }

    public Image getImage() {
        return image;
    }

    private boolean usesHalDngMetadata() {
        // CameraMetadata.getKeys() includes vendor keys present on this result.
        for (CaptureResult.Key<?> key : captureResult.getKeys()) {
            if ("org.lineageos.lumia.camera.dngWin".equals(key.getName())) {
                return true;
            }
        }
        return false;
    }

    /** Writes the dng file to the supplied output.
     */
    public void writeImage(OutputStream dngOutput) throws IOException {
        if( MyDebug.LOG )
            Log.d(TAG, "writeImage");
        if( captureResult != null && cameraId != null && net.sourceforge.opencamera.LumiaWindowsArc.flag("persist.debug.lumia.arc_dng")
                && !usesHalDngMetadata() ) {
            // R19: the Windows DNG (original ARC encoder); null keeps DngCreator
            byte [] windows = net.sourceforge.opencamera.LumiaWindowsArc.windowsDng(image, captureResult, cameraId);
            if( windows != null ) {
                dngOutput.write(windows);
                return;
            }
        }
        try {
            dngCreator.writeImage(dngOutput, image);
        }
        catch(AssertionError e) {
            // have had AssertionError from OnePlus 5 on Google Play; rethrow as an IOException so it's handled
            // in the same way
            MyDebug.logStackTrace(TAG, "failed to write SNG image", e);
            throw new IOException();
        }
        catch(IllegalStateException e) {
            // have had IllegalStateException from Galaxy Note 8 on Google Play; rethrow as an IOException so it's handled
            // in the same way
            MyDebug.logStackTrace(TAG, "failed to write SNG image", e);
            throw new IOException();
        }
    }

    /** Closes the image. Must be called to free up resources when no longer needed. After calling
     *  this method, this object should not be used.
     */
    public void close() {
        if( MyDebug.LOG )
            Log.d(TAG, "close");
        image.close();
        dngCreator.close();
        closed = true;
        net.sourceforge.opencamera.LumiaPrimaryArcIdentity exact = primaryLease;
        if (exact != null) exact.acknowledgeRawClosed(this);
    }
}
