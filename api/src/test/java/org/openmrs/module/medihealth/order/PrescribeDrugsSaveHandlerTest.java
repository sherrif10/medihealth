package org.openmrs.module.medihealth.order;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;
import org.openmrs.Order;

public class PrescribeDrugsSaveHandlerTest {
	
	@Test
	public void newRevisedAndRenewedDrugOrdersNeedAPrescriber() {
		assertTrue(PrescribeDrugsSaveHandler.needsPrescriber(Order.Action.NEW));
		assertTrue(PrescribeDrugsSaveHandler.needsPrescriber(Order.Action.REVISE));
		assertTrue(PrescribeDrugsSaveHandler.needsPrescriber(Order.Action.RENEW));
		assertTrue(PrescribeDrugsSaveHandler.needsPrescriber(null));
	}
	
	@Test
	public void discontinuingADrugOrderDoesNot() {
		assertFalse(PrescribeDrugsSaveHandler.needsPrescriber(Order.Action.DISCONTINUE));
	}
}
