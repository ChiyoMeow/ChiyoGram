package io.github.chiyomeow.chiyogram.features.media;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import io.github.chiyomeow.chiyogram.core.config.ConfigStores;
import io.github.chiyomeow.chiyogram.features.media.download.DownloadFilterPolicy;

public class MediaDownloadPolicyTest {

    @Before
    public void setUp() {
        ConfigStores.InMemoryConfigStore mainStore = new ConfigStores.InMemoryConfigStore(ConfigStores.STORE_MAIN);
        ConfigStores.setFactoryForTesting(name -> ConfigStores.STORE_MAIN.equals(name)
                ? mainStore
                : new ConfigStores.InMemoryConfigStore(name));
        DownloadFilterPolicy.registerAll();
    }

    @After
    public void tearDown() {
        ConfigStores.resetForTesting();
    }

    @Test
    public void defaultsBlockBothWin32ExecutablesAndArchives() {
        assertTrue(DownloadFilterPolicy.DISABLE_AUTO_DOWNLOAD_WIN32_EXECUTABLE.get());
        assertTrue(DownloadFilterPolicy.DISABLE_AUTO_DOWNLOAD_ARCHIVE.get());

        assertTrue(DownloadFilterPolicy.isAutoDownloadDisabledFor("setup.EXE"));
        assertTrue(DownloadFilterPolicy.isAutoDownloadDisabledFor("script.ps1"));
        assertTrue(DownloadFilterPolicy.isAutoDownloadDisabledFor("payload.apk"));
        assertTrue(DownloadFilterPolicy.isAutoDownloadDisabledFor("bundle.tar.gz"));
        assertFalse(DownloadFilterPolicy.isAutoDownloadDisabledFor("photo.jpg"));
        assertFalse(DownloadFilterPolicy.isAutoDownloadDisabledFor("report.pdf"));
    }

    @Test
    public void togglesIndependentlyControlExecutableAndArchiveBlocking() {
        DownloadFilterPolicy.DISABLE_AUTO_DOWNLOAD_WIN32_EXECUTABLE.set(false);
        DownloadFilterPolicy.DISABLE_AUTO_DOWNLOAD_ARCHIVE.set(true);
        assertFalse(DownloadFilterPolicy.isAutoDownloadDisabledFor("installer.msi"));
        assertTrue(DownloadFilterPolicy.isAutoDownloadDisabledFor("release.zip"));

        DownloadFilterPolicy.DISABLE_AUTO_DOWNLOAD_WIN32_EXECUTABLE.set(true);
        DownloadFilterPolicy.DISABLE_AUTO_DOWNLOAD_ARCHIVE.set(false);
        assertTrue(DownloadFilterPolicy.isAutoDownloadDisabledFor("installer.msi"));
        assertFalse(DownloadFilterPolicy.isAutoDownloadDisabledFor("release.zip"));
    }

    @Test
    public void handlesNullEmptyAndExtensionlessFileNamesSafely() {
        assertFalse(DownloadFilterPolicy.isAutoDownloadDisabledFor(null));
        assertFalse(DownloadFilterPolicy.isAutoDownloadDisabledFor(""));
        assertFalse(DownloadFilterPolicy.isAutoDownloadDisabledFor("README"));
        assertFalse(DownloadFilterPolicy.isAutoDownloadDisabledFor("trailingdot."));
    }
}
