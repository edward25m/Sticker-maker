package com.edward.stickermaker;

/** Video colours (brightness + two colour planes) to normal red-green-blue pixels. */
final class Yuv {
    private Yuv() {}

    /** step > 1 also shrinks the picture by averaging brightness over step x step blocks. */
    static void toArgb(byte[] y, int yRow, int yPix, byte[] u, byte[] v, int cRow, int cPix,
                       int left, int top, int outW, int outH, int step, boolean hd, boolean full, int[] out) {
        // fixed point, 16 bits
        final int off = full ? 0 : 16, ky = full ? 65536 : 76309;
        double c = full ? 1.0 : 255.0 / 224.0;
        final int rv = (int) Math.round((hd ? 1.5748 : 1.402) * c * 65536), gu = (int) Math.round((hd ? 0.187324 : 0.344136) * c * 65536);
        final int gv = (int) Math.round((hd ? 0.468124 : 0.714136) * c * 65536), bu = (int) Math.round((hd ? 1.8556 : 1.772) * c * 65536);
        final int area = step * step;
        for (int oy = 0; oy < outH; oy++) {
            int sy = top + oy * step;
            int cy = (sy + step / 2) / 2;
            for (int ox = 0; ox < outW; ox++) {
                int sx = left + ox * step, sum = 0;
                for (int j = 0; j < step; j++) {
                    int i = (sy + j) * yRow + sx * yPix;
                    for (int k = 0; k < step; k++, i += yPix) sum += y[i] & 0xFF;
                }
                int ci = cy * cRow + (sx + step / 2) / 2 * cPix;
                int uu = (u[ci] & 0xFF) - 128, vv = (v[ci] & 0xFF) - 128;
                int yy = (sum / area - off) * ky + 32768;
                int r = (yy + rv * vv) >> 16, g = (yy - gu * uu - gv * vv) >> 16, b = (yy + bu * uu) >> 16;
                if ((r & ~255) != 0) r = r < 0 ? 0 : 255;
                if ((g & ~255) != 0) g = g < 0 ? 0 : 255;
                if ((b & ~255) != 0) b = b < 0 ? 0 : 255;
                out[oy * outW + ox] = 0xFF000000 | r << 16 | g << 8 | b;
            }
        }
    }
}
