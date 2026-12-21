package org.openmrs.module.medihealth.order;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

import org.junit.Test;
import org.openmrs.Encounter;
import org.openmrs.Order;
import org.openmrs.TestOrder;
import org.openmrs.Visit;
import org.openmrs.VisitType;
import org.openmrs.annotation.Handler;

public class OrderLabTestsSaveHandlerTest {
	
	private static final String WALK_IN = OrderLabTestsSaveHandler.DEFAULT_WALK_IN_VISIT_TYPE;
	
	private static final String OPD = "287463d3-2233-4c69-9851-5841a1f5e109";
	
	private static Visit visit(String visitTypeUuid) {
		VisitType type = new VisitType();
		type.setUuid(visitTypeUuid);
		Visit visit = new Visit();
		visit.setVisitType(type);
		return visit;
	}
	
	@Test
	public void handlesTestOrdersOnly() {
		Handler h = OrderLabTestsSaveHandler.class.getAnnotation(Handler.class);
		assertEquals(1, h.supports().length);
		assertEquals(TestOrder.class, h.supports()[0]);
	}
	
	@Test
	public void privilegeNames() {
		assertEquals("Order Lab Tests", OrderLabTestsSaveHandler.ORDER_LAB_TESTS);
		assertEquals("Order Walk-In Lab Tests", OrderLabTestsSaveHandler.ORDER_WALK_IN_LAB_TESTS);
		assertTrue(OrderLabTestsSaveHandler.needsOrderer(null));
		assertTrue(OrderLabTestsSaveHandler.needsOrderer(Order.Action.NEW));
		assertTrue(OrderLabTestsSaveHandler.needsOrderer(Order.Action.REVISE));
		assertTrue(OrderLabTestsSaveHandler.needsOrderer(Order.Action.RENEW));
		assertFalse(OrderLabTestsSaveHandler.needsOrderer(Order.Action.DISCONTINUE));
	}
	
	@Test
	public void walkInVisitOnlyWhenTheVisitTypeIsListed() {
		Set<String> walkIn = Collections.singleton(WALK_IN);
		assertTrue(OrderLabTestsSaveHandler.isWalkInVisit(visit(WALK_IN), walkIn));
		assertFalse("a clinic (OPD) visit is not a walk-in", OrderLabTestsSaveHandler.isWalkInVisit(visit(OPD), walkIn));
		assertFalse("no visit", OrderLabTestsSaveHandler.isWalkInVisit(null, walkIn));
		assertFalse("visit without a type", OrderLabTestsSaveHandler.isWalkInVisit(new Visit(), walkIn));
		assertFalse("no walk-in visit types configured",
		    OrderLabTestsSaveHandler.isWalkInVisit(visit(WALK_IN), Collections.<String> emptySet()));
	}
	
	@Test
	public void visitComesFromTheOrderEncounter() {
		TestOrder order = new TestOrder();
		assertNull(OrderLabTestsSaveHandler.visitOf(order));
		Encounter encounter = new Encounter();
		order.setEncounter(encounter);
		assertNull(OrderLabTestsSaveHandler.visitOf(order));
		Visit v = visit(WALK_IN);
		encounter.setVisit(v);
		assertSame(v, OrderLabTestsSaveHandler.visitOf(order));
	}
	
	@Test
	public void visitTypeListIsCommaSeparated() {
		assertEquals(new LinkedHashSet<String>(Arrays.asList(WALK_IN, OPD)),
		    OrderLabTestsSaveHandler.parseUuids(" " + WALK_IN + " , ," + OPD + " "));
		assertTrue(OrderLabTestsSaveHandler.parseUuids("").isEmpty());
		assertTrue(OrderLabTestsSaveHandler.parseUuids(null).isEmpty());
	}
}
