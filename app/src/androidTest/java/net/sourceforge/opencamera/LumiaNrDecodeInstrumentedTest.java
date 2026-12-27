// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera;

import android.graphics.Bitmap;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.ByteArrayOutputStream;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.*;

/** Actual Android JPEG decoder A/B on small generated neutral images only.
 * No camera, user files, app media or storage permissions. */
@RunWith(AndroidJUnit4.class)
public final class LumiaNrDecodeInstrumentedTest {
    private static byte[] jpeg(int width, int height, int index) {
        Bitmap bitmap=Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888);
        try {
            int[] pixels=new int[width*height];
            for(int y=0;y<height;y++) for(int x=0;x<width;x++) {
                int r=32+(x*3+y*5+index*17)%192;
                int g=32+(x*2+y*7+index*23)%192;
                int b=32+(x*5+y*3+index*11)%192;
                pixels[y*width+x]=0xff000000|(r<<16)|(g<<8)|b;
            }
            bitmap.setPixels(pixels,0,width,0,0,width,height);
            ByteArrayOutputStream bytes=new ByteArrayOutputStream();
            assertTrue(bitmap.compress(Bitmap.CompressFormat.JPEG,95,bytes));
            return bytes.toByteArray();
        } finally {
            bitmap.recycle();
        }
    }

    private static byte[] digest(byte[] jpeg) throws Exception {
        return MessageDigest.getInstance("SHA-256").digest(jpeg);
    }

    private static int[] pixels(Bitmap bitmap) {
        int w=bitmap.getWidth(),h=bitmap.getHeight();
        int[] values=new int[w*h];
        bitmap.getPixels(values,0,w,0,0,w,h);
        return values;
    }

    @Test public void actualAndroidSequentialAndSmpDecode() throws Exception {
        for(int[] size:new int[][]{{256,192},{321,241}}) {
            List<byte[]> images=new ArrayList<>();
            List<byte[]> hashes=new ArrayList<>();
            for(int i=0;i<4;i++) {
                byte[] source=jpeg(size[0],size[1],i);
                images.add(source);
                hashes.add(digest(source));
            }
            for(int sample:new int[]{1,2}) {
                List<Bitmap> parallel=ImageUtils.loadBitmaps(images,-1,sample);
                assertNotNull(parallel);
                try {
                    assertEquals(images.size(),parallel.size());
                    for(int i=0;i<images.size();i++) {
                        Bitmap a=parallel.get(i);
                        Bitmap b=ImageUtils.loadBitmap(images.get(i),false,sample);
                        assertNotNull(b);
                        try {
                            assertNotNull(a);
                            assertEquals(a.getWidth(),b.getWidth());
                            assertEquals(a.getHeight(),b.getHeight());
                            assertEquals(a.getDensity(),b.getDensity());
                            assertEquals(a.getConfig(),b.getConfig());
                            assertEquals(a.isMutable(),b.isMutable());
                            assertArrayEquals(pixels(a),pixels(b));
                            assertArrayEquals(hashes.get(i),digest(images.get(i)));
                        } finally {
                            b.recycle();
                        }
                    }
                } finally {
                    for(Bitmap bitmap:parallel) if(bitmap!=null) bitmap.recycle();
                }
            }
        }
    }

    @Test public void actualAndroidMixedDecodeOptions() throws Exception {
        List<byte[]> images=new ArrayList<>();
        List<byte[]> hashes=new ArrayList<>();
        int[][] sizes={{256,192},{321,241},{128,96},{257,193}};
        for(int i=0;i<sizes.length;i++) {
            byte[] source=jpeg(sizes[i][0],sizes[i][1],i);
            images.add(source);
            hashes.add(digest(source));
        }
        // Ordinary heterogeneous inputs, each supported mutability mode and sampling.
        for(int sample:new int[]{1,2}) for(int mutableId:new int[]{-1,2,-2}) {
            List<Bitmap> parallel=ImageUtils.loadBitmaps(images,mutableId,sample);
            assertNotNull(parallel);
            try {
                assertEquals(images.size(),parallel.size());
                for(int i=0;i<images.size();i++) {
                    boolean mutable=(i==mutableId || mutableId==-2);
                    Bitmap a=parallel.get(i);
                    Bitmap b=ImageUtils.loadBitmap(images.get(i),mutable,sample);
                    assertNotNull(b);
                    try {
                        assertNotNull(a);
                        assertEquals(a.getWidth(),b.getWidth());
                        assertEquals(a.getHeight(),b.getHeight());
                        assertEquals(a.getDensity(),b.getDensity());
                        assertEquals(a.getConfig(),b.getConfig());
                        assertEquals(mutable,a.isMutable());
                        assertEquals(a.isMutable(),b.isMutable());
                        assertArrayEquals(pixels(a),pixels(b));
                        assertArrayEquals(hashes.get(i),digest(images.get(i)));
                    } finally {
                        b.recycle();
                    }
                }
            } finally {
                for(Bitmap bitmap:parallel) if(bitmap!=null) bitmap.recycle();
            }
        }
    }
}
