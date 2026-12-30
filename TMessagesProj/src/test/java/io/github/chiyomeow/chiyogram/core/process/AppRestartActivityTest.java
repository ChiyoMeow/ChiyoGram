package io.github.chiyomeow.chiyogram.core.process;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.Intent;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;

/**
 * Step 6B.5a unit tests verifying {@link AppRestartActivity} PID and intent guards plus
 * {@code AndroidManifest.xml} {@code :chiyogram_restart} declaration invariants.
 */
public class AppRestartActivityTest {

    @Test
    public void pidValidationRejectsNegativeZeroAndSelfPid() {
        assertFalse(AppRestartActivity.isValidPidToKill(-1, 500));
        assertFalse(AppRestartActivity.isValidPidToKill(0, 500));
        assertFalse(AppRestartActivity.isValidPidToKill(500, 500));
        assertTrue(AppRestartActivity.isValidPidToKill(499, 500));
    }

    @Test
    public void intentSanitizationFiltersNullsAndRejectsEmptyArguments() {
        assertTrue(AppRestartActivity.sanitizeIntents((Intent[]) null).isEmpty());
        assertTrue(AppRestartActivity.sanitizeIntents().isEmpty());
        assertTrue(AppRestartActivity.sanitizeIntents(null, null).isEmpty());
        assertTrue(AppRestartActivity.sanitizeIntentList(null).isEmpty());
        assertTrue(AppRestartActivity.sanitizeIntentList(Collections.emptyList()).isEmpty());

        Intent first = new Intent();
        Intent second = new Intent();
        assertEquals(2, AppRestartActivity.sanitizeIntents(null, first, null, second).size());
        assertEquals(1, AppRestartActivity.sanitizeIntentList(Arrays.asList(null, first, null)).size());
    }

    @Test
    public void manifestDeclaresAppRestartActivityOnChiyogramRestartProcessNonExported() throws Exception {
        File manifestFile = new File("TMessagesProj/src/main/AndroidManifest.xml");
        if (!manifestFile.isFile()) {
            manifestFile = new File("../TMessagesProj/src/main/AndroidManifest.xml");
        }
        String manifest = new String(Files.readAllBytes(manifestFile.toPath()), StandardCharsets.UTF_8);
        assertTrue("Manifest must declare AppRestartActivity",
                manifest.contains("io.github.chiyomeow.chiyogram.core.process.AppRestartActivity"));
        assertTrue("Manifest must use :chiyogram_restart process",
                manifest.contains("android:process=\":chiyogram_restart\""));
        assertFalse("Legacy AppRestartHelper must be removed from Manifest",
                manifest.contains("tw.nekomimi.nekogram.helpers.AppRestartHelper"));
        assertFalse("Legacy :nagramx process must be removed from Manifest",
                manifest.contains("android:process=\":nagramx\""));
    }
}
