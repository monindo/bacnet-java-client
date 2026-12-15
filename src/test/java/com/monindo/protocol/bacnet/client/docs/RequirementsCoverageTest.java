package com.monindo.protocol.bacnet.client.docs;

import com.monindo.protocol.bacnet.docs.RequirementsCoverage;
import org.junit.jupiter.api.Test;

/** Traceability of bacnet-client (see {@link RequirementsCoverage}, in the bacnet-common test-jar). */
class RequirementsCoverageTest {

    @Test
    void traceabilityIsConsistentAndTheMatrixIsCurrent() throws Exception {
        RequirementsCoverage.check();
    }
}
