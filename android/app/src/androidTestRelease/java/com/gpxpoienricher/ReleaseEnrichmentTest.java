package com.gpxpoienricher;

import android.app.Activity;
import android.app.Instrumentation;
import android.os.Bundle;
import android.util.Log;
import com.chaquo.python.PyObject;
import com.chaquo.python.Python;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import javax.xml.parsers.DocumentBuilderFactory;
import kotlin.Unit;
import org.json.JSONObject;
import org.w3c.dom.Element;

public class ReleaseEnrichmentTest extends Instrumentation {
    @Override
    public void onCreate(Bundle arguments) {
        super.onCreate(arguments);
        start();
    }

    @Override
    public void onStart() {
        waitForIdleSync();
        Bundle result = new Bundle();
        try {
            enrichTrack();
        } catch (Exception | AssertionError | LinkageError failure) {
            result.putString("stream", Log.getStackTraceString(failure));
            finish(Activity.RESULT_CANCELED, result);
            return;
        }
        result.putString("release-enrichment", "passed");
        finish(Activity.RESULT_OK, result);
    }

    private void enrichTrack() throws Exception {
        File workDir = Files.createTempDirectory(getTargetContext().getCacheDir().toPath(), "enrich").toFile();
        File input = new File(workDir, "input.gpx");
        File output = new File(workDir, "output.gpx");
        try {
            Files.write(input.toPath(), """
                <gpx xmlns="http://www.topografix.com/GPX/1/1" version="1.1" creator="CI">
                  <trk><trkseg>
                    <trkpt lat="0.0" lon="0.0"/>
                    <trkpt lat="0.002" lon="0.0"/>
                  </trkseg></trk>
                </gpx>
                """.getBytes(StandardCharsets.UTF_8));

            List<String> messages = new ArrayList<>();
            LogCallback callback = new LogCallback(message -> {
                messages.add(message);
                return Unit.INSTANCE;
            });
            File profiles = new File(getTargetContext().getFilesDir(), "profiles");
            PyObject builtins = Python.getInstance().getModule("builtins");
            PyObject scope = builtins.callAttr("dict");
            builtins.callAttr("exec", """
                from unittest.mock import patch
                import gpx_bridge
                import gpx_poi_enricher.enricher as engine

                def enrich(input_path, output_path, profiles_path, callback):
                    response = {"elements": [
                        {"type": "node", "id": 7, "lat": 0.001, "lon": 0.0,
                         "tags": {"name": "Fixture Aquarium", "tourism": "aquarium"}}
                    ]}
                    with (
                        patch.object(engine, "detect_country_segments", lambda points, *a, **k: {"EN": points}),
                        patch.object(engine, "query_overpass", return_value=response),
                    ):
                        return gpx_bridge.enrich(
                            input_path, output_path, "aquarium", profiles_path, None, None, callback
                        )
                """, scope);
            JSONObject result = new JSONObject(builtins.callAttr("eval", "enrich", scope).call(
                input.getAbsolutePath(), output.getAbsolutePath(), profiles.getAbsolutePath(), callback
            ).toString());
            require(result.getBoolean("ok") && result.getInt("poi_count") == 1, result.toString());
            require(messages.contains("Loaded 2 track points."), "Missing Python progress message: " + messages);

            String namespace = "http://www.topografix.com/GPX/1/1";
            var factory = DocumentBuilderFactory.newInstance();
            factory.setNamespaceAware(true);
            var document = factory.newDocumentBuilder().parse(output);
            var root = document.getDocumentElement();
            require(namespace.equals(root.getNamespaceURI()) && "gpx".equals(root.getLocalName()),
                "Output isn't a GPX 1.1 document");
            var waypoints = document.getElementsByTagNameNS(namespace, "wpt");
            require(waypoints.getLength() == 1, "Expected one waypoint, got " + waypoints.getLength());
            var names = ((Element) waypoints.item(0)).getElementsByTagNameNS(namespace, "name");
            require(names.getLength() == 1 && "Fixture Aquarium".equals(names.item(0).getTextContent()),
                "Output is missing the fixture waypoint name");
        } finally {
            input.delete();
            output.delete();
            workDir.delete();
        }
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
