package com.carrito.camera;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.carrito.camera.CameraService.CameraUrls;
import com.carrito.common.ApiException;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;

class CameraServiceTest {

    static byte[] jpeg(int width, int height) throws Exception {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(image, "jpeg", out);
        return out.toByteArray();
    }

    @Test
    void ipWebcamUrlsAreDerivedFromAnyOfItsForms() {
        for (String input : new String[] {"http://192.168.1.5:8080", "http://192.168.1.5:8080/",
                "http://192.168.1.5:8080/video", "http://192.168.1.5:8080/shot.jpg"}) {
            CameraUrls urls = CameraService.normalize(input);
            assertEquals("http://192.168.1.5:8080/video", urls.streamUrl());
            assertEquals("http://192.168.1.5:8080/shot.jpg", urls.snapshotUrl());
            assertEquals("ipwebcam", urls.kind());
        }
    }

    @Test
    void otherAppsUseTheSameUrlForBoth() {
        CameraUrls urls = CameraService.normalize("http://10.0.0.3:4747/mjpegfeed");
        assertEquals(urls.streamUrl(), urls.snapshotUrl());
        assertEquals("generic", urls.kind());
    }

    @Test
    void emptyMeansNotConfiguredAndBadSchemesAreRejected() {
        assertFalse(CameraService.normalize("  ").configured());
        assertThrows(ApiException.class, () -> CameraService.normalize("rtsp://10.0.0.3/live"));
        assertThrows(ApiException.class, () -> CameraService.normalize("192.168.1.5:8080"));
    }

    @Test
    void extractsFirstFrameFromMultipartStream() throws Exception {
        byte[] frame = jpeg(64, 48);
        ByteArrayOutputStream stream = new ByteArrayOutputStream();
        for (int i = 0; i < 2; i++) {
            stream.write(("--myboundary\r\nContent-Type: image/jpeg\r\nContent-Length: " + frame.length
                    + "\r\n\r\n").getBytes(StandardCharsets.ISO_8859_1));
            stream.write(frame);
            stream.write("\r\n".getBytes(StandardCharsets.ISO_8859_1));
        }
        String boundary = CameraService.boundaryOf("multipart/x-mixed-replace; boundary=--myboundary");
        assertEquals("myboundary", boundary);
        byte[] extracted = CameraService.extractFirstJpeg(new ByteArrayInputStream(stream.toByteArray()),
                boundary, 1_000_000);
        assertArrayEquals(frame, extracted);
        byte[] fallback = CameraService.extractFirstJpeg(new ByteArrayInputStream(stream.toByteArray()),
                null, 1_000_000);
        assertArrayEquals(frame, fallback);
    }

    @Test
    void garbageHasNoFrame() throws Exception {
        assertNull(CameraService.extractFirstJpeg(new ByteArrayInputStream(new byte[] {1, 2, 3}), null, 1000));
    }

    @Test
    void resizeKeepsAspectRatio() throws Exception {
        byte[] small = CameraService.resize(jpeg(1280, 720), 480, 0.8f);
        BufferedImage image = ImageIO.read(new ByteArrayInputStream(small));
        assertNotNull(image);
        assertEquals(480, image.getWidth());
        assertEquals(270, image.getHeight());
        assertTrue(CameraService.toDataUrl(small, 100, 0.5f).startsWith("data:image/jpeg;base64,"));
    }
}
