package kz.foodsave.fileservice.application;

import kz.foodsave.shared.domain.exception.FoodSaveException;
import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.zip.CRC32;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DecodeBoundedTest {

    private static byte[] png(int w, int h) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB), "png", out);
        return out.toByteArray();
    }

    /** PNG с заголовком на огромный размер: декодер не должен даже пытаться его раскрыть. */
    private static byte[] pngHeaderOnly(int w, int h) {
        ByteBuffer ihdr = ByteBuffer.allocate(13).putInt(w).putInt(h).put((byte) 8).put((byte) 2).put((byte) 0).put((byte) 0).put((byte) 0);
        CRC32 crc = new CRC32();
        crc.update("IHDR".getBytes(StandardCharsets.US_ASCII));
        crc.update(ihdr.array());
        return ByteBuffer.allocate(8 + 4 + 4 + 13 + 4)
                .put(new byte[]{(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1a, '\n'})
                .putInt(13).put("IHDR".getBytes(StandardCharsets.US_ASCII)).put(ihdr.array()).putInt((int) crc.getValue())
                .array();
    }

    @Test
    void smallImageDecodesAtFullSize() throws IOException {
        BufferedImage img = FileService.decodeBounded(png(640, 480), "image/png");
        assertThat(img.getWidth()).isEqualTo(640);
        assertThat(img.getHeight()).isEqualTo(480);
    }

    @Test
    void largePhotoIsSubsampledNotRejected() throws IOException {
        BufferedImage img = FileService.decodeBounded(png(5000, 3000), "image/png"); // 15 Мп
        assertThat((long) img.getWidth() * img.getHeight()).isLessThanOrEqualTo(FileService.TARGET_PIXELS);
        assertThat(img.getWidth()).isEqualTo(2500);
    }

    @Test
    void decompressionBombIsRejectedFromHeader() {
        assertThatThrownBy(() -> FileService.decodeBounded(pngHeaderOnly(30_000, 30_000), "image/png"))
                .isInstanceOf(FoodSaveException.class).hasFieldOrPropertyWithValue("code", "IMAGE_TOO_LARGE");
    }

    @Test
    void pngLabelledAsJpegStillWorks() throws IOException {
        // Клиенты ставят тип по расширению — штатные JPEG/PNG декодеры безопасны, не отбиваем.
        assertThat(FileService.decodeBounded(png(10, 10), "image/jpeg").getWidth()).isEqualTo(10);
    }

    @Test
    void oversizedSideIsRejectedEvenIfAreaIsSmall() {
        assertThatThrownBy(() -> FileService.decodeBounded(pngHeaderOnly(20_000, 10), "image/png"))
                .isInstanceOf(FoodSaveException.class).hasFieldOrPropertyWithValue("code", "IMAGE_TOO_LARGE");
    }

    @Test
    void garbageIsNotAnImage() throws IOException {
        assertThat(FileService.decodeBounded("not an image".getBytes(StandardCharsets.UTF_8), "image/png")).isNull();
    }
}
