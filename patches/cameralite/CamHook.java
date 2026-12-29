package com.jellystar.camhook;

import android.content.ContentUris;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.provider.MediaStore;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

public final class CamHook {
    public static final String GALLERY_PKG = "org.fossify.gallery";

    public static Intent buildFallbackIntent(Object pmObj) {
        if (pmObj instanceof PackageManager) {
            Intent launch = ((PackageManager) pmObj).getLaunchIntentForPackage(GALLERY_PKG);
            if (launch != null) {
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                return launch;
            }
        }
        Intent fallback = new Intent(Intent.ACTION_MAIN);
        fallback.addCategory(Intent.CATEGORY_LAUNCHER);
        fallback.setClassName(GALLERY_PKG, "org.fossify.gallery.activities.MainActivity");
        fallback.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        return fallback;
    }

    public static Intent buildGalleryIntent(Object contextObj, Object optionalDam) {
        Context ctx = (contextObj instanceof Context) ? (Context) contextObj : null;
        Uri mediaUri = null;
        String mime = null;

        if (optionalDam != null) {
            try {
                Method isPresent = optionalDam.getClass().getMethod("isPresent");
                if (Boolean.TRUE.equals(isPresent.invoke(optionalDam))) {
                    Method get = optionalDam.getClass().getMethod("get");
                    Object dam = get.invoke(optionalDam);
                    if (dam != null) {
                        for (Field f : dam.getClass().getDeclaredFields()) {
                            f.setAccessible(true);
                            Object val = f.get(dam);
                            if (val instanceof Uri && mediaUri == null) {
                                mediaUri = (Uri) val;
                            } else if (val instanceof String && mime == null) {
                                mime = (String) val;
                            }
                        }
                    }
                }
            } catch (Throwable ignored) {
            }
        }

        if (mediaUri == null && ctx != null) {
            Cursor c = null;
            try {
                Uri filesUri = MediaStore.Files.getContentUri("external");
                String sel = MediaStore.Files.FileColumns.MEDIA_TYPE + "="
                        + MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE + " OR "
                        + MediaStore.Files.FileColumns.MEDIA_TYPE + "="
                        + MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO;
                c = ctx.getContentResolver().query(
                    filesUri,
                    new String[]{
                        MediaStore.Files.FileColumns._ID,
                        MediaStore.Files.FileColumns.MEDIA_TYPE,
                        MediaStore.Files.FileColumns.MIME_TYPE
                    },
                    sel,
                    null,
                    MediaStore.Files.FileColumns.DATE_ADDED + " DESC"
                );
                if (c != null && c.moveToFirst()) {
                    long id = c.getLong(0);
                    int mediaType = c.getInt(1);
                    String m = c.getString(2);
                    if (mediaType == MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO) {
                        mediaUri = ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, id);
                        mime = (m != null && !m.isEmpty()) ? m : "video/mp4";
                    } else {
                        mediaUri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id);
                        mime = (m != null && !m.isEmpty()) ? m : "image/jpeg";
                    }
                }
            } catch (Throwable ignored) {
            } finally {
                if (c != null) try { c.close(); } catch (Throwable ignored) {}
            }
        }

        if (mediaUri != null) {
            if ((mime == null || mime.isEmpty()) && ctx != null) {
                try {
                    mime = ctx.getContentResolver().getType(mediaUri);
                } catch (Throwable ignored) {
                }
            }
            if (mime == null || mime.isEmpty()) {
                mime = mediaUri.toString().contains("/video/") ? "video/*" : "image/*";
            }
            Intent review = new Intent("com.android.camera.action.REVIEW");
            review.setDataAndType(mediaUri, mime);
            review.setPackage(GALLERY_PKG);
            review.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            if (ctx == null || ctx.getPackageManager().resolveActivity(review, 0) != null) {
                return review;
            }
            Intent view = new Intent(Intent.ACTION_VIEW);
            view.setDataAndType(mediaUri, mime);
            view.setPackage(GALLERY_PKG);
            view.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            if (ctx.getPackageManager().resolveActivity(view, 0) != null) {
                return view;
            }
        }

        return buildFallbackIntent(ctx != null ? ctx.getPackageManager() : null);
    }
}
