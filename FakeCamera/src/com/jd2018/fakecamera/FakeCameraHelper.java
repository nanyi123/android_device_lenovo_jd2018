/*
 * Copyright (c) 2026 The crDroid Android Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.jd2018.fakecamera;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.media.ExifInterface;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.IBinder;
import android.os.Parcel;
import android.os.ServiceManager;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public final class FakeCameraHelper {
    public static final int MEDIA_PHOTO = 0;
    public static final int MEDIA_VIDEO = 1;

    private static final String TAG = "FakeCameraHelper";
    private static final String PREFS_NAME = "fake_camera_prefs";
    private static final String KEY_ENABLED = "enabled";
    private static final String KEY_MEDIA_TYPE = "media_type";
    private static final String KEY_PACKAGES = "target_packages";
    private static final String PHOTO_FILE_NAME = "fake_camera.jpg";
    private static final String VIDEO_FILE_NAME = "fake_camera.mp4";
    private static final int MAX_EDGE_PX = 4096;
    private static final int MAX_VIDEO_BYTES = 32 * 1024 * 1024;
    private static final int CHUNK_SIZE = 512 * 1024;
    private static final int TX_FAKE_CAMERA_UPLOAD_MEDIA = IBinder.FIRST_CALL_TRANSACTION + 0x464C;

    private FakeCameraHelper() {}

    public static File getPhotoFile(Context context) {
        return new File(context.getFilesDir(), PHOTO_FILE_NAME);
    }

    public static File getVideoFile(Context context) {
        return new File(context.getFilesDir(), VIDEO_FILE_NAME);
    }

    public static int getMediaType(Context context) {
        return prefs(context).getInt(KEY_MEDIA_TYPE, MEDIA_PHOTO);
    }

    public static void setMediaType(Context context, int mediaType) {
        prefs(context).edit().putInt(KEY_MEDIA_TYPE, mediaType).apply();
    }

    public static File getActiveMediaFile(Context context) {
        return getMediaType(context) == MEDIA_VIDEO ? getVideoFile(context) : getPhotoFile(context);
    }

    public static boolean isEnabled(Context context) {
        return prefs(context).getBoolean(KEY_ENABLED, false);
    }

    public static Set<String> getTargetPackages(Context context) {
        Set<String> saved = prefs(context).getStringSet(KEY_PACKAGES, null);
        return saved != null ? new HashSet<>(saved) : new HashSet<>();
    }

    public static void saveConfig(Context context, boolean enabled, Set<String> packages) {
        prefs(context).edit()
                .putBoolean(KEY_ENABLED, enabled)
                .putStringSet(KEY_PACKAGES, new HashSet<>(packages))
                .apply();
    }

    public static boolean savePhotoFromUri(Context context, Uri uri) {
        Bitmap decoded = null;
        try {
            int orientation = ExifInterface.ORIENTATION_NORMAL;
            try (InputStream exifIn = context.getContentResolver().openInputStream(uri)) {
                if (exifIn != null) {
                    ExifInterface exif = new ExifInterface(exifIn);
                    orientation = exif.getAttributeInt(
                            ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL);
                }
            } catch (Exception ignored) {
            }

            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            try (InputStream in = context.getContentResolver().openInputStream(uri)) {
                BitmapFactory.decodeStream(in, null, bounds);
            }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
                return false;
            }

            int sample = 1;
            int maxDim = Math.max(bounds.outWidth, bounds.outHeight);
            while (maxDim / sample > MAX_EDGE_PX * 2) {
                sample *= 2;
            }

            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = sample;
            try (InputStream in = context.getContentResolver().openInputStream(uri)) {
                decoded = BitmapFactory.decodeStream(in, null, opts);
            }
            if (decoded == null) {
                return false;
            }

            Bitmap transformed = applyExifAndScale(decoded, orientation);
            if (transformed != decoded) {
                decoded.recycle();
                decoded = transformed;
            }

            File outFile = getPhotoFile(context);
            try (FileOutputStream fos = new FileOutputStream(outFile)) {
                if (!decoded.compress(Bitmap.CompressFormat.JPEG, 92, fos)) {
                    return false;
                }
            }
            if (outFile.exists() && outFile.length() > 0) {
                setMediaType(context, MEDIA_PHOTO);
                return true;
            }
            return false;
        } catch (Exception e) {
            Log.e(TAG, "savePhotoFromUri failed", e);
            return false;
        } finally {
            if (decoded != null && !decoded.isRecycled()) {
                decoded.recycle();
            }
        }
    }

    // Returns: 0 = ok, -1 = error, -2 = too large
    public static int saveVideoFromUri(Context context, Uri uri) {
        File outFile = getVideoFile(context);
        File tmpFile = new File(context.getFilesDir(), VIDEO_FILE_NAME + ".tmp");
        try (InputStream in = context.getContentResolver().openInputStream(uri);
             FileOutputStream fos = new FileOutputStream(tmpFile)) {
            if (in == null) return -1;
            byte[] buf = new byte[64 * 1024];
            long total = 0;
            int n;
            while ((n = in.read(buf)) >= 0) {
                total += n;
                if (total > MAX_VIDEO_BYTES) {
                    tmpFile.delete();
                    return -2;
                }
                fos.write(buf, 0, n);
            }
            if (total == 0) {
                tmpFile.delete();
                return -1;
            }
        } catch (Exception e) {
            Log.e(TAG, "saveVideoFromUri failed", e);
            tmpFile.delete();
            return -1;
        }
        if (!tmpFile.renameTo(outFile)) {
            tmpFile.delete();
            return -1;
        }
        setMediaType(context, MEDIA_VIDEO);
        return 0;
    }

    public static Bitmap loadPreviewThumbnail(Context context) {
        int type = getMediaType(context);
        if (type == MEDIA_VIDEO) {
            File v = getVideoFile(context);
            if (!v.exists() || v.length() == 0) return null;
            MediaMetadataRetriever mmr = new MediaMetadataRetriever();
            try {
                mmr.setDataSource(v.getAbsolutePath());
                return mmr.getFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
            } catch (Exception e) {
                return null;
            } finally {
                try {
                    mmr.release();
                } catch (Exception ignored) {
                }
            }
        }
        File f = getPhotoFile(context);
        if (!f.exists() || f.length() == 0) return null;
        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inSampleSize = 4;
        return BitmapFactory.decodeFile(f.getAbsolutePath(), opts);
    }

    private static Bitmap applyExifAndScale(Bitmap src, int orientation) {
        Matrix matrix = new Matrix();
        switch (orientation) {
            case ExifInterface.ORIENTATION_ROTATE_90:
                matrix.postRotate(90);
                break;
            case ExifInterface.ORIENTATION_ROTATE_180:
                matrix.postRotate(180);
                break;
            case ExifInterface.ORIENTATION_ROTATE_270:
                matrix.postRotate(270);
                break;
            case ExifInterface.ORIENTATION_FLIP_HORIZONTAL:
                matrix.postScale(-1, 1);
                break;
            case ExifInterface.ORIENTATION_FLIP_VERTICAL:
                matrix.postScale(1, -1);
                break;
            default:
                break;
        }

        int w = src.getWidth();
        int h = src.getHeight();
        int maxDim = Math.max(w, h);
        if (maxDim > MAX_EDGE_PX) {
            float scale = (float) MAX_EDGE_PX / maxDim;
            matrix.postScale(scale, scale);
        }

        if (matrix.isIdentity()) {
            return src;
        }
        return Bitmap.createBitmap(src, 0, 0, w, h, matrix, true);
    }

    public static boolean disableInCameraService(Context context) {
        IBinder cameraBinder = ServiceManager.getService("media.camera");
        if (cameraBinder == null) {
            return false;
        }
        try {
            return sendChunk(cameraBinder, false, getMediaType(context),
                    new ArrayList<>(), 0, 0, new byte[0]);
        } catch (Exception e) {
            Log.e(TAG, "disableInCameraService failed", e);
            return false;
        }
    }

    public static boolean applyToCameraService(Context context) {
        boolean enabled = isEnabled(context);
        int mediaType = getMediaType(context);
        Set<String> packages = getTargetPackages(context);
        List<Integer> uids = new ArrayList<>();
        PackageManager pm = context.getPackageManager();
        for (String pkg : packages) {
            try {
                uids.add(pm.getPackageUid(pkg, 0));
            } catch (PackageManager.NameNotFoundException ignored) {
            }
        }

        IBinder cameraBinder = ServiceManager.getService("media.camera");
        if (cameraBinder == null) {
            Log.w(TAG, "media.camera service unavailable");
            return false;
        }

        try {
            File activeFile = getActiveMediaFile(context);
            byte[] allBytes = (activeFile.exists() && activeFile.length() > 0)
                    ? Files.readAllBytes(activeFile.toPath())
                    : new byte[0];

            int totalSize = allBytes.length;
            if (totalSize == 0) {
                return sendChunk(cameraBinder, enabled, mediaType, uids, 0, 0, new byte[0]);
            }

            for (int offset = 0; offset < totalSize; offset += CHUNK_SIZE) {
                int end = Math.min(totalSize, offset + CHUNK_SIZE);
                byte[] chunk = Arrays.copyOfRange(allBytes, offset, end);
                if (!sendChunk(cameraBinder, enabled, mediaType, uids, totalSize, offset, chunk)) {
                    return false;
                }
            }
            Log.i(TAG, "Applied fake camera: enabled=" + enabled + ", type=" + mediaType
                    + ", uids=" + uids.size() + ", bytes=" + totalSize);
            return true;
        } catch (Exception e) {
            Log.e(TAG, "applyToCameraService failed", e);
            return false;
        }
    }

    private static boolean sendChunk(IBinder cameraBinder, boolean enabled, int mediaType,
                                     List<Integer> uids, int totalSize, int offset, byte[] chunk)
            throws Exception {
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInt(enabled ? 1 : 0);
            data.writeInt(mediaType);
            data.writeInt(uids.size());
            for (int uid : uids) {
                data.writeInt(uid);
            }
            data.writeInt(totalSize);
            data.writeInt(offset);
            data.writeByteArray(chunk);
            cameraBinder.transact(TX_FAKE_CAMERA_UPLOAD_MEDIA, data, reply, 0);
            reply.readException();
            return true;
        } finally {
            reply.recycle();
            data.recycle();
        }
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }
}
