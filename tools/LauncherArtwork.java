import java.awt.*;
import java.awt.geom.*;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.ArrayList;
import java.util.regex.Pattern;
import javax.imageio.ImageIO;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.Element;

/**
 * Build Android TV bitmaps from the app's own wordmark. Run from the project root with JDK 17
 *   java -Djava.awt.headless=true tools/LauncherArtwork.java
 * No installed fonts, OS-specific renderers or network resources required.
 */
class LauncherArtwork {
    static final Path RES = Path.of("app/src/main/res");
    static final List<Path2D> paths = new ArrayList<>();
    static final Pattern tokens = Pattern.compile("[MHVLCQZ]|-?[0-9]+(?:\\.[0-9]+)?");

    static Path2D path(String data) {
        var input = tokens.matcher(data);
        var p = new Path2D.Double();
        java.util.function.DoubleSupplier n = () -> {
            if (!input.find()) throw new IllegalArgumentException("truncated path");
            return Double.parseDouble(input.group());
        };
        while (input.find()) {
            switch (input.group()) {
                case "M" -> p.moveTo(n.getAsDouble(), n.getAsDouble());
                case "L" -> p.lineTo(n.getAsDouble(), n.getAsDouble());
                case "H" -> p.lineTo(n.getAsDouble(), p.getCurrentPoint().getY());
                case "V" -> p.lineTo(p.getCurrentPoint().getX(), n.getAsDouble());
                case "C" -> p.curveTo(n.getAsDouble(), n.getAsDouble(), n.getAsDouble(), n.getAsDouble(), n.getAsDouble(), n.getAsDouble());
                case "Q" -> p.quadTo(n.getAsDouble(), n.getAsDouble(), n.getAsDouble(), n.getAsDouble());
                case "Z" -> p.closePath();
                default -> throw new IllegalArgumentException("unexpected path command");
            }
        }
        return p;
    }

    static Color color(int rgb) { return new Color(rgb); }

    static void fill(Graphics2D g, Shape shape, Paint paint) {
        g.setPaint(paint);
        g.fill(shape);
    }

    static BufferedImage render(int width, int height, boolean banner) {
        int factor = 4;
        var master = new BufferedImage(width * factor, height * factor, BufferedImage.TYPE_INT_ARGB);
        var g = master.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        double k = height * factor / 100.0;
        g.scale(k, k);
        float w = (float)width * 100 / height;
        Shape panel = banner ? new Rectangle2D.Float(0, 0, w, 100)
            : new RoundRectangle2D.Float(0, 0, w, 100, 39, 39);
        fill(g, panel, new LinearGradientPaint(0, 0, w * .80f, 100,
            new float[]{0, .49f, 1}, new Color[]{color(0x103B7F), color(0x081A4D), color(0x121238)}));
        fill(g, panel, new RadialGradientPaint(w * .02f, 106, w * .74f,
            new float[]{0, .48f, 1}, new Color[]{color(0x108DE9), new Color(0x531358C9, true), new Color(0x001358C9, true)}));
        fill(g, panel, new RadialGradientPaint(w, 13, w * .64f, new float[]{0, 1},
            new Color[]{new Color(0xC75446EA, true), new Color(0x003F37CF, true)}));
        if (!banner) {
            g.setStroke(new BasicStroke(.9f));
            g.setPaint(new GradientPaint(0, 0, new Color(0x86DAF9FF, true), 0, 84, new Color(0x213786FA, true)));
            g.draw(new RoundRectangle2D.Float(.6f, .6f, w - 1.2f, 98.8f, 38, 38));
        }
        g.translate(banner ? 19.5 : 13, banner ? 28 : 15);
        g.scale(banner ? .45 : .74, banner ? .45 : .74);
        fill(g, paths.get(0), new LinearGradientPaint(65, 7, 18, 94, new float[]{0, .5f, 1},
            new Color[]{color(0xF2FEFF), color(0x77F0FF), color(0x4DABFF)}));
        fill(g, paths.get(1), new LinearGradientPaint(60, 7, 83, 94, new float[]{0, .5f, 1},
            new Color[]{color(0xE9FAFF), color(0x83DEFF), color(0x8475FF)}));
        fill(g, paths.get(2), Color.WHITE);
        if (banner) {
            g.translate(115, 2);
            fill(g, paths.get(3), Color.WHITE);
            g.translate(101, 0);
            fill(g, paths.get(4), Color.WHITE);
        }
        g.dispose();
        var output = new BufferedImage(width, height, banner ? BufferedImage.TYPE_INT_RGB : BufferedImage.TYPE_INT_ARGB);
        g = output.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        g.drawImage(master, 0, 0, width, height, null);
        g.dispose();
        return output;
    }

    public static void main(String[] args) throws Exception {
        var xml = DocumentBuilderFactory.newInstance();
        xml.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        var doc = xml.newDocumentBuilder().parse(RES.resolve("drawable/wordmark.xml").toFile());
        var nodes = doc.getElementsByTagName("path");
        for (int i = 0; i < nodes.getLength(); i++) {
            paths.add(path(((Element)nodes.item(i)).getAttribute("android:pathData")));
        }
        if (paths.size() != 5) throw new IllegalStateException("check wordmark paths");
        var names = List.of("mdpi", "hdpi", "xhdpi", "xxhdpi", "xxxhdpi");
        var scales = List.of(2, 3, 4, 6, 8);
        for (int i = 0; i < names.size(); i++) {
            var folder = Files.createDirectories(RES.resolve("mipmap-" + names.get(i)));
            int unit = scales.get(i);
            ImageIO.write(render(40 * unit, 40 * unit, false), "png", folder.resolve("arc_icon.png").toFile());
            ImageIO.write(render(80 * unit, 45 * unit, true), "png", folder.resolve("arc_banner.png").toFile());
        }
    }
}
