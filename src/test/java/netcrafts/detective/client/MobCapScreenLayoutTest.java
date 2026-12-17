package netcrafts.detective.client;

import com.thecsdev.commonmc.api.client.gui.TElement;
import com.thecsdev.commonmc.api.client.gui.panel.TPanelElement;
import com.thecsdev.commonmc.api.client.gui.screen.TScreen;
import com.thecsdev.commonmc.api.client.gui.util.TInputContext;
import com.thecsdev.commonmc.client.mixin.hooks.AccessorTElement;
import netcrafts.detective.query.MobQueryOptions;
import netcrafts.detective.query.ProfileOptions;
import netcrafts.detective.network.ChunkLoaderNetworking;
import netcrafts.detective.query.ChunkLoaderQuery.LoaderType;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MobCapScreenLayoutTest {
    @Test
    void profileLinkActivatesOnFirstPrimaryClickButNotWhenReleasedOutside() {
        class TestLink extends MobCapScreen.ProfileLinkWidget implements AccessorTElement {
            public void _tick() {}
            public void _hoverGainedCallback() {}
            public void _hoverLostCallback() {}
            public void _focusGainedCallback() {}
            public void _focusLostCallback() {}
            public void _dragStartCallback() {}
            public void _dragEndCallback() {}
        }
        var screen = new TScreen() {
            @Override protected void initCallback() {}
        };
        var link = new TestLink();
        screen.addRel(link);
        screen.hoveredElementProperty().set(link, MobCapScreenLayoutTest.class);
        var clicks = new java.util.concurrent.atomic.AtomicInteger();
        link.eClicked.clearListeners();
        link.eClicked.addListener(ignored -> clicks.incrementAndGet());
        var main = TInputContext.InputDiscoveryPhase.MAIN;
        assertTrue(link.inputCallback(main, TInputContext.ofMousePress(0, 0, 0, 0)));
        assertTrue(link.inputCallback(main, TInputContext.ofMouseRelease(0, 0, 0, 0)));
        assertEquals(1, clicks.get());
        assertTrue(link.inputCallback(main, TInputContext.ofMousePress(0, 0, 0, 0)));
        screen.hoveredElementProperty().set(null, MobCapScreenLayoutTest.class);
        assertTrue(link.inputCallback(main, TInputContext.ofMouseRelease(0, 0, 0, 0)));
        assertEquals(1, clicks.get());
    }

    @Test
    void chunkLinksRequireMatchingFullDimensionIdentifier() {
        assertTrue(MobCapScreen.sameChunkDimension("minecraft:overworld", "minecraft:overworld"));
        assertFalse(MobCapScreen.sameChunkDimension("other:overworld", "minecraft:overworld"));
        assertFalse(MobCapScreen.sameChunkDimension("minecraft:the_nether", "minecraft:overworld"));
    }

    @Test
    void chunkRowsKeepBothEndpointsOnOneLineInNetherFirstOrder() {
        var ow = new ChunkLoaderNetworking.Endpoint("minecraft:overworld", 8, 16, 2);
        var nether = new ChunkLoaderNetworking.Endpoint("minecraft:the_nether", 1, 2, 3);
        var parts = MobCapScreen.chunkParts(new ChunkLoaderNetworking.Row(LoaderType.PORTAL, ow, nether));
        assertEquals(nether, parts.get(1).endpoint());
        assertEquals(ow, parts.get(3).endpoint());
        assertTrue(parts.get(1).text().contains("(1, 2)"));
        assertTrue(parts.get(3).text().contains("(8, 16)"));
        assertTrue(parts.stream().noneMatch(part -> part.text().contains("\n") || part.text().contains("\r")));

        var unmatched = MobCapScreen.chunkParts(new ChunkLoaderNetworking.Row(LoaderType.PORTAL, ow, null));
        assertEquals(null, unmatched.get(1).endpoint());
        assertEquals(ow, unmatched.get(3).endpoint());
        var custom = new ChunkLoaderNetworking.Endpoint("example:the_end", 3, 4, 0);
        var pearl = MobCapScreen.chunkParts(new ChunkLoaderNetworking.Row(LoaderType.ENDER_PEARL, custom, null));
        assertEquals(custom, pearl.get(1).endpoint());
        assertTrue(pearl.get(1).text().contains("example:the_end"));
    }

    @Test
    void locateChunkCountShowsTypeOnlyForLocateSummary() {
        assertEquals("  -  3 minecraft:minecart",
                MobCapScreen.chunkDescription(3, "minecraft:minecart", true));
        assertEquals("  -  3", MobCapScreen.chunkDescription(3, "minecraft:minecart", false));
    }

    @Test
    void dashboardProfilesAllTypesWithoutDebugForEveryScope() {
        for (var scope : MobQueryOptions.Scope.values()) {
            if (scope == MobQueryOptions.Scope.RANGE) continue;
            var options = MobCapScreen.dashboardProfileOptions("100", scope, "");
            assertEquals(new ProfileOptions("all", 100, scope, 0, false), options);
            assertEquals(new ProfileOptions("all", 100, MobQueryOptions.Scope.RANGE, 0, false),
                    MobCapScreen.dashboardProfileOptions("100", scope, "0"));
        }
    }

    @Test
    void playerSelectionOverridesAndThenRestoresNormalProfileSettings() {
        var selected = MobCapScreen.dashboardProfileOptions("250", MobQueryOptions.Scope.NETHER, "", "Alex");
        assertEquals(new ProfileOptions("all", 100, MobQueryOptions.Scope.RANGE, 10, false), selected);
        var cleared = MobCapScreen.dashboardProfileOptions("250", MobQueryOptions.Scope.NETHER, "", "");
        assertEquals(new ProfileOptions("all", 250, MobQueryOptions.Scope.NETHER, 0, false), cleared);
    }

    @Test
    void hotspotThresholdRequiresANonNegativeFiniteNumber() {
        assertEquals(0.0, MobCapScreen.parseHotspotThreshold("0"));
        assertEquals(2.5, MobCapScreen.parseHotspotThreshold("2.5"));
        org.junit.jupiter.api.Assertions.assertNull(MobCapScreen.parseHotspotThreshold(""));
        org.junit.jupiter.api.Assertions.assertNull(MobCapScreen.parseHotspotThreshold("-1"));
        org.junit.jupiter.api.Assertions.assertNull(MobCapScreen.parseHotspotThreshold("NaN"));
        org.junit.jupiter.api.Assertions.assertNull(MobCapScreen.parseHotspotThreshold("Infinity"));
    }

    @Test
    void dynamicallyAddedHeadersInitializeTheirChildren() {
        var panel = new TPanelElement();
        panel.setBounds(10, 20, 320, 200);
        panel.clearAndInit();

        class Header extends TElement {
            private TElement child;

            @Override
            protected void initCallback() {
                child = new TElement();
                child.setBounds(1, 2, 10, 10);
                addRel(child);
            }
        }

        var header = new Header();
        header.setBounds(5, 6, 40, 20);
        MobCapScreen.addInitialized(panel, header);
        assertNotNull(header.child);
        assertEquals(16, header.child.getBounds().x);
        assertEquals(28, header.child.getBounds().y);
    }

    @Test
    void verticalScrollingPreservesHorizontalMargins() {
        var panel = new TPanelElement();
        panel.setBounds(0, 0, 320, 200);
        MobCapScreen.anchorScrollOrigin(panel);
        var content = new TElement();
        content.setBounds(20, 10, 280, 500);
        panel.addRel(content);

        panel.scroll(0, -50);
        assertEquals(20, content.getBounds().x);
        assertEquals(-40, content.getBounds().y);
        panel.scroll(0, 50);
        assertEquals(20, content.getBounds().x);
        assertEquals(10, content.getBounds().y);
    }

    @Test
    void wideChunkResultsCanScrollHorizontallyWithoutMovingVertically() {
        var panel = new TPanelElement();
        panel.setBounds(0, 0, 200, 100);
        MobCapScreen.anchorScrollOrigin(panel);
        var results = new TElement();
        results.setBounds(20, 10, 500, 40);
        panel.addRel(results);

        panel.scroll(-50, 0);
        assertEquals(-30, results.getBounds().x);
        assertEquals(10, results.getBounds().y);
        panel.scroll(50, 0);
        assertEquals(20, results.getBounds().x);
    }
}
