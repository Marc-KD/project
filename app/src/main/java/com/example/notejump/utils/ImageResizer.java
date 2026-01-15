package com.example.notejump.utils;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;

public class ImageResizer {
    public static String resizeImage(String imagePath, int maxWidth, int maxHeight) {
        try {
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(imagePath, options);

            int imageHeight = options.outHeight;
            int imageWidth = options.outWidth;
            String imageType = options.outMimeType;

            int scaleFactor = Math.min(imageWidth / maxWidth, imageHeight / maxHeight);
            if (scaleFactor < 1) {
                scaleFactor = 1;
            }

            options.inJustDecodeBounds = false;
            options.inSampleSize = scaleFactor;

            Bitmap bitmap = BitmapFactory.decodeFile(imagePath, options);

            // Calculate exact scaling
            float scaleWidth = ((float) maxWidth) / imageWidth;
            float scaleHeight = ((float) maxHeight) / imageHeight;
            float scale = Math.min(scaleWidth, scaleHeight);

            Matrix matrix = new Matrix();
            matrix.postScale(scale, scale);

            Bitmap resizedBitmap = Bitmap.createBitmap(
                    bitmap, 0, 0, imageWidth, imageHeight, matrix, false
            );

            bitmap.recycle();

            // Save resized image
            File resizedFile = new File(imagePath.replace(".jpg", "_resized.jpg"));
            FileOutputStream fos = new FileOutputStream(resizedFile);
            resizedBitmap.compress(Bitmap.CompressFormat.JPEG, 85, fos);
            fos.close();
            resizedBitmap.recycle();

            return resizedFile.getAbsolutePath();
        } catch (IOException e) {
            e.printStackTrace();
            return imagePath;
        }
    }
}
