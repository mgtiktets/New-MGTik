package ps.mgtik.hotspot.ops.monitor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OperationLabelTest {
    @Test fun splitsVerbAndPath() {
        assertEquals(OperationVerb.ADD to "/ip/hotspot/user", OperationLabel.parse("api:add /ip/hotspot/user"))
        assertEquals(OperationVerb.COMMAND to "/system reboot", OperationLabel.parse("api:action:reboot /system"))
        assertNull(OperationLabel.parse("api:rate-limited"))
        assertNull(OperationLabel.parse("cloud:get users"))
    }
}
