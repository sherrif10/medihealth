package org.openmrs.module.medihealth.patient;

import org.junit.Test;
import org.openmrs.Patient;
import org.openmrs.PersonAttribute;
import org.openmrs.PersonAttributeType;
import org.openmrs.PersonName;
import org.openmrs.module.medihealth.patient.DuplicatePatients.Level;

import java.text.SimpleDateFormat;
import java.util.Date;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** Duplicate patient scoring: potential vs confirmed, and names alone never block. */
public class DuplicatePatientsTest {
	
	private static Date d(String s) throws Exception {
		return new SimpleDateFormat("yyyy-MM-dd").parse(s);
	}
	
	private static Patient patient(String given, String family, String gender, String dob, boolean estimated, String phone)
	        throws Exception {
		Patient p = new Patient();
		p.addName(new PersonName(given, null, family));
		p.setGender(gender);
		p.setBirthdate(dob == null ? null : d(dob));
		p.setBirthdateEstimated(estimated);
		if (phone != null) {
			PersonAttributeType t = new PersonAttributeType();
			t.setUuid(DuplicatePatients.PHONE_ATTRIBUTE);
			t.setName("Telephone Number");
			PersonAttribute a = new PersonAttribute(t, phone);
			p.addAttribute(a);
		}
		return p;
	}
	
	private static DuplicatePatients.Query query(String given, String family, String gender, String dob, boolean estimated,
	        String phone) throws Exception {
		DuplicatePatients.Query q = new DuplicatePatients.Query();
		q.givenName = given;
		q.familyName = family;
		q.gender = gender;
		q.birthdate = dob == null ? null : d(dob);
		q.birthdateEstimated = estimated;
		if (phone != null) {
			q.phones.add(phone);
		}
		return q;
	}
	
	private static Level level(DuplicatePatients.Query q, Patient p) {
		return DuplicatePatients.score(q, p).level;
	}
	
	@Test
	public void nameSexAndDateOfBirthIsAStrongMatch() throws Exception {
		Patient p = patient("Elizabeth", "Uba", "F", "1990-03-04", false, null);
		assertEquals(Level.STRONG, level(query("elizabeth ", "UBA", "F", "1990-03-04", false, null), p));
		assertEquals(Level.STRONG, level(query("Uba", "Elizabeth", "F", "1990-03-04", false, null), p)); // swapped
	}
	
	@Test
	public void namesAloneNeverBlock() throws Exception {
		Patient p = patient("Musa", "Bello", "M", "1985-01-01", false, null);
		assertEquals(Level.POSSIBLE, level(query("Musa", "Bello", "M", "1999-07-10", false, null), p));
		assertEquals(Level.POSSIBLE, level(query("Musa", "Bello", "M", null, false, null), p));
		assertEquals(Level.NONE, level(query("Musa", "Bello", "F", "1999-07-10", false, null), p));
	}
	
	@Test
	public void sameNameAndPhoneIsStrong() throws Exception {
		Patient p = patient("Ada", "Obi", "F", "1992-01-01", true, "0803 123 4567");
		assertEquals(Level.STRONG, level(query("Ada", "Obi", "F", "1960-01-01", false, "+2348031234567"), p));
	}
	
	@Test
	public void sharedFamilyPhoneWithAnotherNameDoesNotBlock() throws Exception {
		Patient mother = patient("Ada", "Obi", "F", "1992-01-01", false, "08031234567");
		assertEquals(Level.NONE, level(query("Chidi", "Obi", "M", "2020-05-05", false, "08031234567"), mother));
	}
	
	@Test
	public void spellingVariantNeedsMoreThanTheName() throws Exception {
		Patient p = patient("Elizabeth", "Uba", "F", "1990-03-04", false, "08031112222");
		assertEquals(Level.STRONG, level(query("Elisabeth", "Uba", "F", "1990-03-04", false, "08031112222"), p));
		assertEquals(Level.POSSIBLE, level(query("Elisabeth", "Uba", "F", "1990-03-04", false, null), p));
		assertEquals(Level.NONE, level(query("Elisabeth", "Uba", "F", "1970-03-04", false, null), p));
	}
	
	@Test
	public void estimatedAgesWithinAYearAreClose() throws Exception {
		Patient p = patient("Ngozi", "Eze", "F", "1980-01-01", true, "08035556666");
		assertEquals(Level.STRONG, level(query("Ngozi", "Eze", "F", "1980-07-01", true, "08035556666"), p));
		assertEquals(Level.POSSIBLE, level(query("Ngozi", "Eze", "F", "1980-07-01", true, null), p));
	}
	
	@Test
	public void sameUniqueIdentifierIsConfirmed() throws Exception {
		Patient p = patient("Tunde", "Ade", "M", "1975-02-02", false, null);
		org.openmrs.PatientIdentifierType nin = new org.openmrs.PatientIdentifierType();
		nin.setName("National Identification Number (NIN)");
		p.addIdentifier(new org.openmrs.PatientIdentifier("12345678901", nin, null));
		DuplicatePatients.Query q = query("Babatunde", "Adeyemi", "M", null, false, null);
		q.identifiers.add("12345678901");
		assertEquals(Level.CONFIRMED, level(q, p));
	}
	
	@Test
	public void helpers() {
		assertEquals("8031234567", DuplicatePatients.phoneKey("+234 803 123 4567"));
		assertEquals("8031234567", DuplicatePatients.phoneKey("0803-123-4567"));
		assertNull(DuplicatePatients.phoneKey("12345"));
		assertTrue(DuplicatePatients.close("elizabeth", "elisabeth"));
		assertTrue(DuplicatePatients.close("mohammed", "mohamed"));
		assertFalse(DuplicatePatients.close("ada", "ado"));
		assertFalse(DuplicatePatients.close("musa", "bello"));
		assertEquals("0803***4567", DuplicatePatients.mask("0803 123 4567"));
	}
}
