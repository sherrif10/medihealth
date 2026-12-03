package org.openmrs.module.medihealth.order;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;
import org.openmrs.Order;
import org.openmrs.TestOrder;
import org.openmrs.annotation.Handler;

public class OrderLabTestsSaveHandlerTest {
	
	@Test
	public void handlesTestOrdersOnly() {
		Handler h = OrderLabTestsSaveHandler.class.getAnnotation(Handler.class);
		assertEquals(1, h.supports().length);
		assertEquals(TestOrder.class, h.supports()[0]);
	}
	
	@Test
	public void privilegeName() {
		assertEquals("Order Lab Tests", OrderLabTestsSaveHandler.ORDER_LAB_TESTS);
		assertTrue(OrderLabTestsSaveHandler.needsOrderer(null));
		assertTrue(OrderLabTestsSaveHandler.needsOrderer(Order.Action.NEW));
		assertFalse(OrderLabTestsSaveHandler.needsOrderer(Order.Action.DISCONTINUE));
	}
}
