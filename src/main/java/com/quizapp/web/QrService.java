package com.quizapp.web;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.WriterException;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Map;

/** Renders QR codes as PNG bytes (server side, no internet needed). */
public final class QrService {
    public static final int MAX_TEXT = 512;
    private static final int TARGET_PX = 320;

    private QrService() {}

    public static byte[] png(String text) {
        if (text == null || text.isBlank()) throw new IllegalArgumentException("Missing text");
        if (text.length() > MAX_TEXT) throw new IllegalArgumentException("Text too long (max " + MAX_TEXT + ")");
        try {
            BitMatrix m = new QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0,
                    Map.of(EncodeHintType.MARGIN, 2, EncodeHintType.ERROR_CORRECTION_LEVEL, ErrorCorrectionLevel.M));
            int scale = Math.max(1, TARGET_PX / m.getWidth());
            int w = m.getWidth() * scale, h = m.getHeight() * scale;
            BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
            for (int y = 0; y < h; y++) {
                for (int x = 0; x < w; x++) {
                    img.setRGB(x, y, m.get(x / scale, y / scale) ? 0x000000 : 0xFFFFFF);
                }
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            ImageIO.write(img, "png", out);
            return out.toByteArray();
        } catch (WriterException | IOException e) {
            throw new IllegalArgumentException("Could not encode QR code: " + e.getMessage());
        }
    }
}
