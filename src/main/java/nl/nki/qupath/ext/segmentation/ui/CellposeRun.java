package nl.nki.qupath.ext.segmentation.ui;

import nl.nki.qupath.ext.segmentation.mixer.CellposeParameters;
import qupath.lib.objects.PathObject;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;

/**
 * One Cellpose run in this session, kept for comparing runs in the preview: the detections it created per parent
 * annotation (BIOP removes them from the image on the next run in the same annotation) and the settings used.
 */
record CellposeRun(int number, LocalTime time, String settingsJson, CellposeParameters params,
                   Map<PathObject, List<PathObject>> detectionsByParent) {

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm");

    int nDetections() {
        return detectionsByParent.values().stream().mapToInt(List::size).sum();
    }

    @Override
    public String toString() {
        return String.format("Run %d · %s · %s · Ø %s µm · prob %s · flow %s · %d cells", number, TIME.format(time),
                params.getModel(), fmt(params.getDiameterMicrons()), fmt(params.getCellprobThreshold()),
                fmt(params.getFlowThreshold()), nDetections());
    }

    private static String fmt(double v) {
        return v == Math.rint(v) ? String.valueOf((long) v) : String.valueOf(v);
    }
}
