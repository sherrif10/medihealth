package org.openmrs.module.medihealth.web.controller;

import org.apache.commons.lang3.StringUtils;
import org.openmrs.api.APIAuthenticationException;
import org.openmrs.api.context.Context;
import org.openmrs.module.medihealth.patient.DuplicatePatients;
import org.openmrs.module.webservices.rest.web.RestConstants;
import org.openmrs.module.webservices.rest.web.v1_0.controller.BaseRestController;
import org.openmrs.util.PrivilegeConstants;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;

import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * MediHealth (2026-12-08): GET /ws/rest/v1/medihealth/duplicates - possible duplicates of a patient
 * about to be registered, among the patients the user's PHC can see (see {@link DuplicatePatients}
 * ). Phones are masked. "level" is the strongest match: NONE, POSSIBLE, STRONG or CONFIRMED; STRONG
 * and CONFIRMED hold the registration until someone reviews it.
 */
@Controller
@RequestMapping(value = "/rest/" + RestConstants.VERSION_1 + "/medihealth/duplicates")
public class DuplicatePatientsRestController extends BaseRestController {
	
	@RequestMapping(method = RequestMethod.GET)
	@ResponseBody
	public ResponseEntity<Object> check(@RequestParam(value = "givenName", required = false) String givenName,
	        @RequestParam(value = "middleName", required = false) String middleName,
	        @RequestParam(value = "familyName", required = false) String familyName,
	        @RequestParam(value = "gender", required = false) String gender,
	        @RequestParam(value = "birthdate", required = false) String birthdate,
	        @RequestParam(value = "birthdateEstimated", required = false) Boolean birthdateEstimated,
	        @RequestParam(value = "phone", required = false) List<String> phones,
	        @RequestParam(value = "identifier", required = false) List<String> identifiers,
	        @RequestParam(value = "excludePatient", required = false) String excludePatient) {
		if (!Context.isAuthenticated()) {
			return error(HttpStatus.UNAUTHORIZED, "Please log in");
		}
		if (!Context.hasPrivilege(PrivilegeConstants.GET_PATIENTS)) {
			return error(HttpStatus.FORBIDDEN, "Checking for duplicate patients needs the privilege \"Get Patients\"");
		}
		DuplicatePatients.Query q = new DuplicatePatients.Query();
		q.givenName = givenName;
		q.middleName = middleName;
		q.familyName = familyName;
		q.gender = StringUtils.trimToNull(gender);
		q.birthdateEstimated = Boolean.TRUE.equals(birthdateEstimated);
		if (StringUtils.isNotBlank(birthdate)) {
			try {
				q.birthdate = new SimpleDateFormat("yyyy-MM-dd").parse(birthdate.trim().substring(0,
				    Math.min(10, birthdate.trim().length())));
			}
			catch (ParseException e) {
				return error(HttpStatus.BAD_REQUEST, "birthdate must look like 1990-05-21");
			}
		}
		if (phones != null) {
			q.phones.addAll(phones);
		}
		if (identifiers != null) {
			q.identifiers.addAll(identifiers);
		}
		q.excludePatientUuid = StringUtils.trimToNull(excludePatient);
		Map<String, Object> out = new LinkedHashMap<String, Object>();
		out.put("enabled", DuplicatePatients.enabled());
		if (!DuplicatePatients.enabled()) {
			out.put("level", DuplicatePatients.Level.NONE.name());
			out.put("matches", new ArrayList<Object>());
			return new ResponseEntity<Object>(out, HttpStatus.OK);
		}
		try {
			List<DuplicatePatients.Match> matches = DuplicatePatients.find(q);
			List<Map<String, Object>> list = new ArrayList<Map<String, Object>>();
			for (DuplicatePatients.Match m : matches) {
				if (list.size() < 10) {
					list.add(DuplicatePatients.describe(m));
				}
			}
			out.put("level", DuplicatePatients.strongest(matches).name());
			out.put("reviewAttributeType", DuplicatePatients.REVIEW_ATTRIBUTE);
			out.put("matches", list);
			return new ResponseEntity<Object>(out, HttpStatus.OK);
		}
		catch (APIAuthenticationException e) {
			return error(HttpStatus.FORBIDDEN, e.getMessage());
		}
	}
	
	/** The "not a duplicate" review notes: of one patient, or the latest 100 (administrators). */
	@RequestMapping(value = "/reviews", method = RequestMethod.GET)
	@ResponseBody
	public ResponseEntity<Object> reviews(@RequestParam(value = "patient", required = false) String patientUuid) {
		if (!Context.isAuthenticated()) {
			return error(HttpStatus.UNAUTHORIZED, "Please log in");
		}
		String patient = StringUtils.trimToNull(patientUuid);
		if (patient == null ? !Context.getAuthenticatedUser().isSuperUser() : !Context
		        .hasPrivilege(PrivilegeConstants.GET_PATIENTS)) {
			return error(HttpStatus.FORBIDDEN, "Not allowed to see duplicate reviews");
		}
		if (patient != null && Context.getPatientService().getPatientByUuid(patient) == null) {
			return error(HttpStatus.NOT_FOUND, "No such patient");
		}
		Map<String, Object> out = new LinkedHashMap<String, Object>();
		out.put("results", DuplicatePatients.reviews(patient, 100));
		return new ResponseEntity<Object>(out, HttpStatus.OK);
	}
	
	private static ResponseEntity<Object> error(HttpStatus status, String message) {
		Map<String, Object> e = new LinkedHashMap<String, Object>();
		e.put("message", message);
		Map<String, Object> body = new LinkedHashMap<String, Object>();
		body.put("error", e);
		return new ResponseEntity<Object>(body, status);
	}
}
