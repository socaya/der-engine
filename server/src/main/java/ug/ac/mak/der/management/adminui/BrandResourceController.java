package ug.ac.mak.der.management.adminui;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Objects;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

/**
 * Serves DER brand assets at {@code /brand/**}. The admin UI's
 * SignIn fallback and the client runtime's SignInHeading both use
 * root-relative {@code /brand/*.svg} paths; without this
 * controller the DER server returns 401 on those requests and the
 * browser renders a broken image on the sign-in page.
 *
 * <p>Looks up files in two places:
 *   1. Filesystem: {@code <der.admin-ui.dist>/brand/<file>} (so a
 *      running dev server picks up asset changes after a
 *      {@code vite build}).
 *   2. Classpath: {@code static/admin/brand/<file>} (so the
 *      bundled DER JAR also serves them without a filesystem
 *      dist directory).
 *
 * <p>Must be permitAll in SecurityConfig for the pre-auth sign-in
 * page to render.
 */
@Controller
public class BrandResourceController {

    private final Path distRoot;

    public BrandResourceController(
            @Value("${der.admin-ui.dist:admin-ui/dist}") final String dist) {
        this.distRoot = Paths.get(Objects.requireNonNull(dist, "dist"))
                .toAbsolutePath().normalize();
    }

    @GetMapping("/brand/**")
    public ResponseEntity<byte[]> serve(final HttpServletRequest request) throws IOException {
        final String uri = request.getRequestURI();
        final String relative = uri.substring("/brand/".length());
        if (relative.isEmpty() || relative.contains("..") || relative.contains("//")) {
            return ResponseEntity.notFound().build();
        }

        // Filesystem first.
        if (Files.isDirectory(distRoot)) {
            final Path target = distRoot.resolve("brand").resolve(relative)
                    .toAbsolutePath().normalize();
            final Path brandRoot = distRoot.resolve("brand").toAbsolutePath().normalize();
            if (target.startsWith(brandRoot) && Files.isRegularFile(target)) {
                return respond(Files.readAllBytes(target), relative);
            }
        }
        // Classpath fallback (packaged JAR).
        final ClassPathResource r = new ClassPathResource("static/admin/brand/" + relative);
        if (r.exists() && r.isReadable()) {
            try (InputStream in = r.getInputStream()) {
                return respond(in.readAllBytes(), relative);
            }
        }
        return ResponseEntity.notFound().build();
    }

    private ResponseEntity<byte[]> respond(final byte[] body, final String relative) {
        final HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.parseMediaType(
                AdminUiController.guessContentTypeByName(relative)));
        // Brand assets rarely change -- cache for an hour, let a
        // rebuild invalidate via a bust-param if needed.
        headers.setCacheControl(CacheControl.maxAge(java.time.Duration.ofHours(1))
                .cachePublic());
        return ResponseEntity.ok().headers(headers).body(body);
    }
}
