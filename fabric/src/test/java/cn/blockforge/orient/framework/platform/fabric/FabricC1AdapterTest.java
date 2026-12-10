// 作者：mryt233
package cn.blockforge.orient.framework.platform.fabric;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class FabricC1AdapterTest {
    @Test void fabricRoutesThreeNewRegistrarInterfaces() {
        var api = new FabricRegistrationApi();
        assertNotNull(api.placementModifiers());
        assertNotNull(api.lootConditions());
        assertNotNull(api.lootPoolEntries());
    }

    @Test void sharedExperimentalFallbackGetsExactlyOneAppendEvenWithEmptyCallbackLists() {
        var standard = new ArrayList<String>();
        var experiment = standard;
        simulateAppend(standard, experiment);
        assertEquals(List.of("trade"), standard);
    }

    @Test void distinctButEqualExperimentalTableAlsoGetsOneAppend() {
        var standard = new ArrayList<String>();
        var experiment = new ArrayList<String>();
        assertEquals(standard, experiment);
        assertNotSame(standard, experiment);
        simulateAppend(standard, experiment);
        assertEquals(List.of("trade"), standard);
        assertEquals(List.of("trade"), experiment);
    }

    private static void simulateAppend(List<String> standard, List<String> experiment) {
        for (boolean rebalanced : new boolean[]{false, true}) {
            var emptyCallbackList = new ArrayList<String>();
            if (FabricRuntimeEvents.appendTrade(rebalanced, standard, experiment)) emptyCallbackList.add("trade");
            (rebalanced ? experiment : standard).addAll(emptyCallbackList);
        }
    }
}
