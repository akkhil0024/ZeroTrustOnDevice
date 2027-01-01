package com.deducethelogic.zerotrust
import org.junit.Assert.*
import org.junit.Test
class ModelRouterTest {
    @Test fun boundedRouting() {
        assertEquals("demo-001",ModelRouter.decide("summary demo-001","READ demo-001").proposal?.arguments?.get("patient_id"))
        assertNull(ModelRouter.decide("summary demo-001","READ demo-002").proposal)
        assertNull(ModelRouter.decide("summary demo-001 demo-002","READ demo-001").proposal)
        assertNull(ModelRouter.decide("summary demo-001","READ demo-001\nSEARCH").proposal)
        assertNull(ModelRouter.decide("export records","EXPORT").proposal)
        assertNull(ModelRouter.decide("unknown","ABSTAIN").proposal)
        assertEquals("search_reference_docs",ModelRouter.decide("reference policy","SEARCH").proposal?.tool)
    }
}
