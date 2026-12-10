// 作者：mryt233
package cn.blockforge.orient.framework.platform.neoforge;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class NeoForgeC1AdapterTest {
    @Test void neoForgeRoutesThreeNewRegistrarInterfaces() {
        var api = new NeoForgeRegistrationApi();
        assertNotNull(api.placementModifiers());
        assertNotNull(api.lootConditions());
        assertNotNull(api.lootPoolEntries());
    }
}
