package org.openmrs.module.medihealth.patient;

import org.apache.commons.lang3.StringUtils;
import org.openmrs.Patient;
import org.openmrs.PatientIdentifier;
import org.openmrs.PersonAttribute;
import org.openmrs.PersonName;
import org.openmrs.User;
import org.openmrs.annotation.Handler;
import org.openmrs.api.APIException;
import org.openmrs.api.handler.SaveHandler;

import java.util.Date;
import java.util.List;

/**
 * MediHealth: a NEW patient that strongly matches one the user's PHC already has (see
 * {@link DuplicatePatients}) is held until someone reviews it: the registration form shows the
 * matches, and saving goes through only with the "Duplicate review" attribute (who reviewed and why
 * this is a different person). Edits of existing patients are never blocked. Global property
 * {@value DuplicatePatients#ENABLED} = false switches it off.
 */
@Handler(supports = Patient.class)
public class DuplicatePatientSaveHandler implements SaveHandler<Patient> {
	
	@Override
	public void handle(Patient patient, User creator, Date dateCreated, String other) {
		if (patient == null || patient.getPatientId() != null) {
			return;
		}
		PersonAttribute review = reviewAttribute(patient);
		if (review != null) {
			// person_attribute.value holds 50 characters: keep the full note in the review log
			DuplicatePatients.logReview(patient, review.getValue());
			review.setValue(DuplicatePatients.shortReviewValue());
			return;
		}
		if (!DuplicatePatients.enabled()) {
			return;
		}
		List<DuplicatePatients.Match> matches = DuplicatePatients.find(queryOf(patient));
		if (DuplicatePatients.strongest(matches).compareTo(DuplicatePatients.Level.STRONG) >= 0) {
			throw new APIException(DuplicatePatients.heldMessage(matches));
		}
	}
	
	static PersonAttribute reviewAttribute(Patient p) {
		for (PersonAttribute a : p.getActiveAttributes()) {
			if (a.getAttributeType() != null && DuplicatePatients.REVIEW_ATTRIBUTE.equals(a.getAttributeType().getUuid())
			        && StringUtils.isNotBlank(a.getValue())) {
				return a;
			}
		}
		return null;
	}
	
	static DuplicatePatients.Query queryOf(Patient p) {
		DuplicatePatients.Query q = new DuplicatePatients.Query();
		PersonName n = p.getPersonName();
		if (n != null) {
			q.givenName = n.getGivenName();
			q.middleName = n.getMiddleName();
			q.familyName = n.getFamilyName();
		}
		q.gender = p.getGender();
		q.birthdate = p.getBirthdate();
		q.birthdateEstimated = Boolean.TRUE.equals(p.getBirthdateEstimated());
		for (PersonAttribute a : p.getActiveAttributes()) {
			if (a.getAttributeType() != null
			        && (DuplicatePatients.PHONE_ATTRIBUTE.equals(a.getAttributeType().getUuid()) || DuplicatePatients.NEXT_OF_KIN_PHONE_NAME
			                .equalsIgnoreCase(a.getAttributeType().getName()))) {
				q.phones.add(a.getValue());
			}
		}
		// only identifiers typed in by the user; a new auto-generated MediHealth ID matches no one
		for (PatientIdentifier i : p.getActiveIdentifiers()) {
			if (i.getIdentifierType() != null && !"Medihealth ID".equalsIgnoreCase(i.getIdentifierType().getName())) {
				q.identifiers.add(i.getIdentifier());
			}
		}
		return q;
	}
}
