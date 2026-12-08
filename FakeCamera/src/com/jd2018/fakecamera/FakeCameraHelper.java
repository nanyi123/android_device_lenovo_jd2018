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
import android.net.Uri;
import android.os.IBinder;
import android.os.Parcel;
import android.os.ParcelFileDescriptor;
import android.os.ServiceManager;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public final class FakeCameraHelper {
    private static final String TAG = "FakeCameraHelper";
    private static final String PREFS_NAME = "fake_camera_prefs";
    private static final String KEY_ENABLED = "enabled";
    private static final String KEY_PACKAGES = "target_packages";
    private static final String PHOTO_FILE_NAME = "fake_camera.jpg";
    private static final int MAX_EDGE_PX = 1920;
    private static final int TX_FAKE_CAMERA_SET_CONFIG = IBinder.FIRST_CALL_TRANSACTION + 0x464B;

    private FakeCameraHelper() {}

    public static File getPhotoFile(Context context) {
        return new File(context.getFilesDir(), PHOTO_FILE_NAME);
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
            return outFile.exists() && outFile.length() > 0;
        } catch (Exception e) {
            Log.e(TAG, "savePhotoFromUri failed", e);
            return false;
        } finally {
            if (decoded != null && !decoded.isRecycled()) {
                decoded.recycle();
            }
        }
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

    public static boolean applyToCameraService(Context context) {
        boolean enabled = isEnabled(context);
        Set<String> packages = getTargetPackages(context);
        List<Integer> uids = new ArrayList<>();
        PackageManager pm = context.getPackageManager();
        for (String pkg : packages) {
            try {
                uids.add(pm.getPackageUid(pkg, 0));
            } catch (PackageManager.NameNotFoundException ignored) {
            }
        }

        File photoFile = getPhotoFile(context);
        IBinder cameraBinder = ServiceManager.getService("media.camera");
        if (cameraBinder == null) {
            Log.w(TAG, "media.camera service unavailable");
            return false;
        }

        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInt(enabled ? 1 : 0);
            data.writeInt(uids.size());
            for (int uid : uids) {
                data.writeInt(uid);
            }
            byte[] jpegBytes = null;
            if (photoFile.exists() && photoFile.length() > 0 && photoFile.length() <= 800 * 1024) {
                jpegBytes = java.nio.file.Files.readAllBytes(photoFile.toPath());
            } else if (photoFile.exists() && photoFile.length() > 800 * 1024) {
                Bitmap bmp = BitmapFactory.decodeFile(photoFile.getAbsolutePath());
                if (bmp != null) {
                    java.io.ByteArrayOutputStream baos = new java.io.ByteArrayOutputStream();
                    int q = 85;
                    do {
                        baos.reset();
                        bmp.compress(Bitmap.CompressFormat.JPEG, q, baos);
                        q -= 10;
                    } while (baos.size() > 750 * 1024 && q >= 35);
                    bmp.recycle();
                    jpegBytes = baos.toByteArray();
                }
            }
            data.writeByteArray(jpegBytes);
            cameraBinder.transact(TX_FAKE_CAMERA_SET_CONFIG, data, reply, 0);
            reply.readException();
            Log.i(TAG, "Applied fake camera config: enabled=" + enabled + ", uids=" + uids.size()
                    + ", bytes=" + (jpegBytes != null ? jpegBytes.length : 0));
            return true;
        } catch (Exception e) {
            Log.e(TAG, "applyToCameraService failed", e);
            return false;
        } finally {
            reply.recycle();
            data.recycle();
        }
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }
}
