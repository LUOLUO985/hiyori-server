package com.hiyori.mall.file;

import com.hiyori.mall.common.BizException;
import com.hiyori.mall.common.ErrorCode;
import com.hiyori.mall.common.Result;
import com.hiyori.mall.config.AppProperties;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.Map;
import java.util.UUID;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageOutputStream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * 商品图片上传（管理员）。
 * 文件名由服务端生成，不使用用户传的文件名，避免路径穿越；类型按文件头魔数判断，
 * 不信任客户端声明的 Content-Type。以后量大了可以换成对象存储（COS / OSS / S3），接口不变。
 *
 * 返回 path（/files/... 相对路径，存进商品表，换域名也不用改数据）和 thumbPath（长边 480 的缩略图，列表用）。
 * 小程序上传前已经压到长边约 1000，这里只再生成缩略图；生成失败就让缩略图和大图用同一张。
 */
@RestController
public class FileController {

    private static final Logger log = LoggerFactory.getLogger(FileController.class);
    private static final int THUMB_EDGE = 480;

    private static final DateTimeFormatter MONTH = DateTimeFormatter.ofPattern("yyyyMM");

    private final Path root;
    private final String publicBaseUrl;

    public FileController(AppProperties props) {
        this.root = Path.of(props.upload().dir()).toAbsolutePath().normalize();
        String base = props.upload().publicBaseUrl();
        this.publicBaseUrl = base.endsWith("/") ? base.substring(0, base.length() - 1) : base;
    }

    @PostMapping("/api/admin/upload")
    public Result<Map<String, String>> upload(@RequestParam("file") MultipartFile file) throws IOException {
        if (file.isEmpty()) {
            throw new BizException(ErrorCode.BAD_REQUEST, "文件为空");
        }
        String ext;
        try (InputStream in = file.getInputStream()) {
            ext = detectImageExt(in.readNBytes(12));
        }
        if (ext == null) {
            throw new BizException(ErrorCode.BAD_REQUEST, "只支持 JPG / PNG / WEBP 图片");
        }

        String month = YearMonth.now().format(MONTH);
        String name = UUID.randomUUID().toString().replace("-", "") + "." + ext;
        Path dir = root.resolve(month);
        Files.createDirectories(dir);
        try (InputStream in = file.getInputStream()) {
            Files.copy(in, dir.resolve(name), StandardCopyOption.REPLACE_EXISTING);
        }
        String rel = month + "/" + name;
        String thumbRel = rel;
        if (!"webp".equals(ext)) { // JDK 自带的 ImageIO 读不了 WEBP
            String thumbName = name.substring(0, name.lastIndexOf('.')) + ".jpg";
            try {
                Files.createDirectories(dir.resolve("thumb"));
                if (writeThumb(dir.resolve(name), dir.resolve("thumb").resolve(thumbName))) {
                    thumbRel = month + "/thumb/" + thumbName;
                }
            } catch (IOException | RuntimeException e) {
                log.warn("缩略图生成失败，沿用原图：{}", rel, e);
            }
        }
        return Result.ok(Map.of(
                "url", publicBaseUrl + "/" + rel,
                "path", "/files/" + rel,
                "thumbPath", "/files/" + thumbRel));
    }

    /** 长边缩到 480，白底转 JPEG（PNG 透明处变白），质量 0.78 */
    static boolean writeThumb(Path src, Path dst) throws IOException {
        BufferedImage img = ImageIO.read(src.toFile());
        if (img == null) return false;
        int w = img.getWidth(), h = img.getHeight();
        double scale = Math.min(1.0, (double) THUMB_EDGE / Math.max(w, h));
        int tw = Math.max(1, (int) Math.round(w * scale)), th = Math.max(1, (int) Math.round(h * scale));
        BufferedImage out = new BufferedImage(tw, th, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = out.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            g.setColor(java.awt.Color.WHITE);
            g.fillRect(0, 0, tw, th);
            g.drawImage(img, 0, 0, tw, th, null);
        } finally {
            g.dispose();
        }
        ImageWriter writer = ImageIO.getImageWritersByFormatName("jpg").next();
        ImageWriteParam param = writer.getDefaultWriteParam();
        param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
        param.setCompressionQuality(0.78f);
        try (OutputStream os = Files.newOutputStream(dst); ImageOutputStream ios = ImageIO.createImageOutputStream(os)) {
            writer.setOutput(ios);
            writer.write(null, new IIOImage(out, null, null), param);
        } finally {
            writer.dispose();
        }
        return true;
    }

    static String detectImageExt(byte[] h) {
        if (h.length >= 3 && (h[0] & 0xFF) == 0xFF && (h[1] & 0xFF) == 0xD8 && (h[2] & 0xFF) == 0xFF) {
            return "jpg";
        }
        if (h.length >= 8 && (h[0] & 0xFF) == 0x89 && h[1] == 'P' && h[2] == 'N' && h[3] == 'G') {
            return "png";
        }
        if (h.length >= 12 && h[0] == 'R' && h[1] == 'I' && h[2] == 'F' && h[3] == 'F'
                && h[8] == 'W' && h[9] == 'E' && h[10] == 'B' && h[11] == 'P') {
            return "webp";
        }
        return null;
    }
}
