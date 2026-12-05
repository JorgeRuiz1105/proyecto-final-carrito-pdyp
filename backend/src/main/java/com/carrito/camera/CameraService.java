package com.carrito.camera;

import com.carrito.common.ApiException;
import com.carrito.common.JsonHttp;
import com.carrito.config.CarritoProperties;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicReference;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.MemoryCacheImageOutputStream;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

@Service
public class CameraService {

    private static final Duration CAPTURE_TIMEOUT = Duration.ofSeconds(8);
    private static final int MAX_BYTES = 8_000_000;

    public record CameraUrls(String input, String streamUrl, String snapshotUrl, String kind, boolean configured) {
    }

    private final JsonHttp http;
    private final AtomicReference<CameraUrls> urls;

    @Autowired
    public CameraService(JsonHttp http, CarritoProperties properties) {
        this(http, properties.services().cameraUrl());
    }

    public CameraService(JsonHttp http, String initialUrl) {
        this.http = http;
        CameraUrls initial;
        try {
            initial = normalize(initialUrl);
        } catch (ApiException e) {
            initial = normalize("");
        }
        this.urls = new AtomicReference<>(initial);
    }

    public CameraUrls urls() {
        return urls.get();
    }

    public CameraUrls configure(String raw) {
        CameraUrls next = normalize(raw);
        urls.set(next);
        return next;
    }

    public byte[] grabJpeg() {
        CameraUrls current = urls.get();
        if (!current.configured()) {
            throw ApiException.badRequest("No hay URL de cámara: configúrala en la pestaña Cámara.");
        }
        HttpResponse<InputStream> response;
        try {
            response = http.stream(current.snapshotUrl(), CAPTURE_TIMEOUT);
        } catch (JsonHttp.Failure e) {
            throw ApiException.badGateway("No se pudo leer la cámara (" + current.snapshotUrl()
                    + "). ¿La app está abierta y el celular en la misma red que el PC?");
        }
        try (InputStream body = response.body()) {
            if (response.statusCode() != 200) {
                throw ApiException.badGateway("La cámara respondió " + response.statusCode() + ".");
            }
            String contentType = response.headers().firstValue("Content-Type").orElse("");
            byte[] jpeg = contentType.toLowerCase(Locale.ROOT).startsWith("image/")
                    ? readAll(body, MAX_BYTES)
                    : extractFirstJpeg(body, boundaryOf(contentType), MAX_BYTES);
            if (jpeg == null || decode(jpeg) == null) {
                throw ApiException.badGateway("La cámara no devolvió una imagen JPEG válida.");
            }
            return jpeg;
        } catch (IOException e) {
            throw ApiException.badGateway("Se cortó la conexión con la cámara: " + e.getMessage());
        }
    }

    static CameraUrls normalize(String raw) {
        String input = raw == null ? "" : raw.trim();
        if (input.isEmpty()) {
            return new CameraUrls("", "", "", "none", false);
        }
        URI uri;
        try {
            uri = new URI(input);
        } catch (URISyntaxException e) {
            throw ApiException.badRequest("La URL de la cámara no es válida.");
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!(scheme.equals("http") || scheme.equals("https")) || uri.getHost() == null) {
            throw ApiException.badRequest("La URL de la cámara debe empezar por http:// (ej: http://192.168.1.5:8080).");
        }
        String path = uri.getPath() == null ? "" : uri.getPath();
        String origin = scheme + "://" + uri.getHost() + (uri.getPort() > 0 ? ":" + uri.getPort() : "");
        String lower = path.toLowerCase(Locale.ROOT);
        String base = null;
        if (path.isEmpty() || path.equals("/")) {
            base = origin;
        } else {
            for (String suffix : new String[] {"/video", "/videofeed", "/shot.jpg", "/photo.jpg"}) {
                if (lower.endsWith(suffix)) {
                    base = origin + path.substring(0, path.length() - suffix.length());
                    break;
                }
            }
        }
        if (base != null) {
            return new CameraUrls(input, base + "/video", base + "/shot.jpg", "ipwebcam", true);
        }
        return new CameraUrls(input, input, input, "generic", true);
    }

    static String boundaryOf(String contentType) {
        int index = contentType.toLowerCase(Locale.ROOT).indexOf("boundary=");
        if (index < 0) {
            return null;
        }
        String boundary = contentType.substring(index + 9).split(";")[0].trim().replace("\"", "");
        if (boundary.startsWith("--")) {
            boundary = boundary.substring(2);
        }
        return boundary.isEmpty() ? null : boundary;
    }

    static byte[] readAll(InputStream in, int maxBytes) throws IOException {
        byte[] data = in.readNBytes(maxBytes + 1);
        if (data.length > maxBytes) {
            throw new IOException("imagen demasiado grande");
        }
        return data;
    }

    // Sin boundary conocido se prueba cada FFD9 hasta que la imagen se pueda decodificar.
    static byte[] extractFirstJpeg(InputStream in, String boundary, int maxBytes) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        byte[] chunk = new byte[16384];
        byte[] marker = boundary == null ? null : ("--" + boundary).getBytes(StandardCharsets.ISO_8859_1);
        int read;
        while ((read = in.read(chunk)) != -1) {
            buffer.write(chunk, 0, read);
            byte[] data = buffer.toByteArray();
            byte[] frame = findFrame(data, marker);
            if (frame != null) {
                return frame;
            }
            if (data.length > maxBytes) {
                break;
            }
        }
        return findFrame(buffer.toByteArray(), null);
    }

    private static byte[] findFrame(byte[] data, byte[] marker) {
        int start = indexOf(data, new byte[] {(byte) 0xFF, (byte) 0xD8}, 0);
        if (start < 0) {
            return null;
        }
        if (marker != null) {
            int next = indexOf(data, marker, start + 2);
            if (next < 0) {
                return null;
            }
            int end = lastIndexOf(data, new byte[] {(byte) 0xFF, (byte) 0xD9}, start + 2, next);
            if (end < 0) {
                return null;
            }
            byte[] frame = java.util.Arrays.copyOfRange(data, start, end + 2);
            return decode(frame) != null ? frame : null;
        }
        int end = indexOf(data, new byte[] {(byte) 0xFF, (byte) 0xD9}, start + 2);
        while (end >= 0) {
            byte[] candidate = java.util.Arrays.copyOfRange(data, start, end + 2);
            if (decode(candidate) != null) {
                return candidate;
            }
            end = indexOf(data, new byte[] {(byte) 0xFF, (byte) 0xD9}, end + 2);
        }
        return null;
    }

    private static int indexOf(byte[] data, byte[] pattern, int from) {
        outer:
        for (int i = Math.max(0, from); i <= data.length - pattern.length; i++) {
            for (int j = 0; j < pattern.length; j++) {
                if (data[i + j] != pattern[j]) {
                    continue outer;
                }
            }
            return i;
        }
        return -1;
    }

    private static int lastIndexOf(byte[] data, byte[] pattern, int from, int to) {
        for (int i = Math.min(to, data.length) - pattern.length; i >= from; i--) {
            if (data[i] == pattern[0] && data[i + 1] == pattern[1]) {
                return i;
            }
        }
        return -1;
    }

    static BufferedImage decode(byte[] jpeg) {
        try {
            return ImageIO.read(new ByteArrayInputStream(jpeg));
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    public static byte[] resize(byte[] jpeg, int maxSide, float quality) {
        BufferedImage source = decode(jpeg);
        if (source == null) {
            throw ApiException.badGateway("El fotograma recibido no es una imagen válida.");
        }
        double scale = Math.min(1.0, (double) maxSide / Math.max(source.getWidth(), source.getHeight()));
        int width = Math.max(1, (int) Math.round(source.getWidth() * scale));
        int height = Math.max(1, (int) Math.round(source.getHeight() * scale));
        BufferedImage target = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = target.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.drawImage(source, 0, 0, width, height, null);
        g.dispose();
        return encodeJpeg(target, quality);
    }

    public static String toDataUrl(byte[] jpeg, int maxSide, float quality) {
        return "data:image/jpeg;base64," + Base64.getEncoder().encodeToString(resize(jpeg, maxSide, quality));
    }

    private static byte[] encodeJpeg(BufferedImage image, float quality) {
        ImageWriter writer = ImageIO.getImageWritersByFormatName("jpeg").next();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (MemoryCacheImageOutputStream stream = new MemoryCacheImageOutputStream(out)) {
            writer.setOutput(stream);
            ImageWriteParam param = writer.getDefaultWriteParam();
            param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
            param.setCompressionQuality(quality);
            writer.write(null, new IIOImage(image, null, null), param);
        } catch (IOException e) {
            throw new IllegalStateException("No se pudo codificar la imagen", e);
        } finally {
            writer.dispose();
        }
        return out.toByteArray();
    }
}
