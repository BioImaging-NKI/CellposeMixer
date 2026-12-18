package nl.nki.qupath.ext.segmentation;

import nl.nki.qupath.ext.segmentation.cellpose.CellposeCheck;
import nl.nki.qupath.ext.segmentation.cellpose.CellposeRunner;
import nl.nki.qupath.ext.segmentation.mixer.MixerSettingsIO;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import qupath.lib.images.ImageData;
import qupath.lib.objects.PathObject;
import qupath.lib.objects.PathObjects;
import qupath.lib.regions.ImagePlane;
import qupath.lib.roi.ROIs;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * Scripting API of CellposeMixer, used by the scripts that <em>Create project script…</em> writes:
 * <pre>
 * nl.nki.qupath.ext.segmentation.CellposeMixer.run(getCurrentImageData(),
 *         buildFilePath(PROJECT_BASE_DIR, 'cellpose_mixer', 'cellpose_mixer_....json'), 'ALL_ANNOTATIONS')
 * </pre>
 * In the script editor, <em>Run for project</em> runs it on every image and saves each one.
 */
public final class CellposeMixer {

    private static final Logger logger = LoggerFactory.getLogger(CellposeMixer.class);

    /** Name of the annotation created for {@link Target#ENTIRE_IMAGE}. */
    public static final String FULL_IMAGE_NAME = "CellposeMixer full image";

    /** What to segment in an image. */
    public enum Target {
        /** Every area annotation that is not inside another annotation (Cellpose would remove nested ones anyway). */
        ALL_ANNOTATIONS("All annotations"),
        /** A locked full-image rectangle annotation (created once, reused on a re-run). */
        ENTIRE_IMAGE("Entire image"),
        /** The area annotation with the largest area. */
        BIGGEST_ANNOTATION("Biggest annotation");

        private final String label;
        Target(String label) { this.label = label; }
        @Override public String toString() { return label; }
    }

    private CellposeMixer() {}

    /**
     * Run Cellpose with a CellposeMixer settings file on one image. Images the settings don't fit (e.g. a channel is
     * missing) or without a target annotation are skipped with a warning in the log, so a project run continues.
     *
     * @param target name of a {@link Target}, e.g. {@code "ALL_ANNOTATIONS"}
     * @return the number of detections created
     */
    public static int run(ImageData<BufferedImage> imageData, String settingsFile, String target) throws IOException {
        if (imageData == null)
            throw new IllegalArgumentException("No image");
        var problems = CellposeCheck.findProblems();
        if (!problems.isEmpty())
            throw new IllegalStateException("Cellpose is not set up:\n" + String.join("\n", problems));
        var settings = MixerSettingsIO.read(Path.of(settingsFile));
        var t = Target.valueOf(target.strip().toUpperCase(Locale.ROOT));
        String name = imageData.getServer().getMetadata().getName();

        var parents = findParents(imageData, t);
        if (parents.isEmpty()) {
            logger.warn("CellposeMixer: {}: no area annotation; skipped", name);
            return 0;
        }
        if (!CellposeRunner.isCalibrated(imageData))
            logger.warn("CellposeMixer: {}: no pixel size; the diameter is used in pixels", name);
        try {
            var result = CellposeRunner.run(imageData, parents, settings, msg -> logger.info("CellposeMixer: {}: {}", name, msg));
            logger.info("CellposeMixer: {}: {} detections in {} annotation(s) in {} s", name, result.nDetections(),
                    result.nAnnotations(), result.millis() / 1000);
            return result.nDetections();
        } catch (IllegalArgumentException e) {
            logger.warn("CellposeMixer: {}: skipped – {}", name, e.getMessage().replace('\n', ' '));
            return 0;
        }
    }

    static List<PathObject> findParents(ImageData<BufferedImage> imageData, Target target) {
        var areaAnnotations = imageData.getHierarchy().getAnnotationObjects().stream()
                .filter(a -> a.getROI() != null && a.getROI().isArea())
                .toList();
        return switch (target) {
            case ALL_ANNOTATIONS -> areaAnnotations.stream().filter(a -> !hasAnnotationAncestor(a)).toList();
            case BIGGEST_ANNOTATION -> areaAnnotations.stream()
                    .max(Comparator.comparingDouble(a -> a.getROI().getArea()))
                    .map(List::of).orElse(List.of());
            case ENTIRE_IMAGE -> List.of(fullImageAnnotation(imageData));
        };
    }

    private static boolean hasAnnotationAncestor(PathObject object) {
        for (var p = object.getParent(); p != null; p = p.getParent())
            if (p.isAnnotation())
                return true;
        return false;
    }

    /**
     * The full-image annotation of an earlier run, or a new one. It's added directly below the root without
     * resolving the hierarchy, so existing annotations are not moved inside it (Cellpose would delete them).
     */
    private static PathObject fullImageAnnotation(ImageData<BufferedImage> imageData) {
        var hierarchy = imageData.getHierarchy();
        var existing = hierarchy.getAnnotationObjects().stream()
                .filter(a -> FULL_IMAGE_NAME.equals(a.getName()))
                .findFirst();
        if (existing.isPresent())
            return existing.get();
        var server = imageData.getServer();
        var annotation = PathObjects.createAnnotationObject(
                ROIs.createRectangleROI(0, 0, server.getWidth(), server.getHeight(), ImagePlane.getDefaultPlane()));
        annotation.setName(FULL_IMAGE_NAME);
        annotation.setLocked(true);
        hierarchy.addObjectBelowParent(hierarchy.getRootObject(), annotation, true);
        return annotation;
    }

    /** Groovy script for the project's scripts folder; {@code settingsFileName} is a file in the cellpose_mixer folder. */
    public static String createScript(String settingsFileName, Target target) {
        return String.format("""
                /*
                 * CellposeMixer – Cellpose with saved mixer settings (generated by CellposeMixer %s).
                 *
                 * To run on all images: Run > Run for project, select the images.
                 * Cellpose replaces ALL objects inside each target annotation; Run for project saves every image.
                 *
                 * target: ALL_ANNOTATIONS    = every area annotation not inside another annotation
                 *         ENTIRE_IMAGE       = a locked full-image annotation '%s' (added once, reused)
                 *         BIGGEST_ANNOTATION = only the area annotation with the largest area
                 * Images with a missing channel or no annotation are skipped (see the log).
                 */
                def settingsFile = buildFilePath(PROJECT_BASE_DIR, '%s', '%s')
                def target = '%s'

                nl.nki.qupath.ext.segmentation.CellposeMixer.run(getCurrentImageData(), settingsFile, target)
                """, SegmentationExtension.version(), FULL_IMAGE_NAME, MixerSettingsIO.FOLDER, settingsFileName, target.name());
    }
}
