package net.sourceforge.opencamera;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.SoundPool;
import android.util.Log;
import android.util.SparseIntArray;

/** Manages loading and playing sounds, via SoundPool.
 */
class SoundPoolManager {
    private static final String TAG = "SoundPoolManager";

    private final Context context;

    private SoundPool sound_pool;
    private SparseIntArray sound_ids;

    SoundPoolManager(Context context) {
        this.context = context;
    }

    // review 23.11 #4: Serialize pool and sample-map access with release.
    synchronized void initSound() {
        if( sound_pool == null ) {
            if( MyDebug.LOG )
                Log.d(TAG, "create new sound_pool");
            {
                AudioAttributes audio_attributes = new AudioAttributes.Builder()
                    .setLegacyStreamType(AudioManager.STREAM_SYSTEM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build();
                sound_pool = new SoundPool.Builder()
                    .setMaxStreams(1)
                    .setAudioAttributes(audio_attributes)
                    .build();
            }
            sound_ids = new SparseIntArray();
        }
    }

    synchronized void releaseSound() {
        if( sound_pool != null ) {
            if( MyDebug.LOG )
                Log.d(TAG, "release sound_pool");
            sound_pool.release();
            sound_pool = null;
            sound_ids = null;
        }
    }

    /* Must be called before playSound (allowing enough time to load the sound).
     */
    synchronized void loadSound(int resource_id) {
        if( sound_pool != null ) {
            if( MyDebug.LOG )
                Log.d(TAG, "loading sound resource: " + resource_id);
            int sound_id = sound_pool.load(context, resource_id, 1);
            if( MyDebug.LOG )
                Log.d(TAG, "    loaded sound: " + sound_id);
            sound_ids.put(resource_id, sound_id);
        }
    }

    /** Loads a sound from a file if it exists and is readable; a missing file is not an error.
     *  @return whether loading was started.
     */
    synchronized boolean loadSoundFile(int key, java.io.File file) {
        if( sound_pool == null || !file.isFile() || !file.canRead() )
            return false;
        try {
            int sound_id = sound_pool.load(file.getAbsolutePath(), 1);
            if( sound_id <= 0 )
                return false;
            sound_ids.put(key, sound_id);
            return true;
        }
        catch(RuntimeException e) {
            Log.e(TAG, "failed to load sound file " + file, e);
            return false;
        }
    }

    synchronized boolean hasSound(int key) {
        return sound_pool != null && sound_ids != null && sound_ids.indexOfKey(key) >= 0;
    }

    /* Must call loadSound first (allowing enough time to load the sound).
     */
    synchronized void playSound(int resource_id) {
        if( sound_pool != null && sound_ids != null ) {
            if( sound_ids.indexOfKey(resource_id) < 0 ) {
                if( MyDebug.LOG )
                    Log.d(TAG, "resource not loaded: " + resource_id);
            }
            else {
                int sound_id = sound_ids.get(resource_id);
                if( MyDebug.LOG )
                    Log.d(TAG, "play sound: " + sound_id);
                sound_pool.play(sound_id, 1.0f, 1.0f, 0, 0, 1);
            }
        }
    }
}
