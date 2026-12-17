package com.example.collectb.identity.web;

import java.util.List;
import java.util.UUID;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import com.example.collectb.identity.security.MfaStepUp;
import com.example.collectb.identity.service.MfaAlreadyEnrolledException;
import com.example.collectb.identity.service.MfaFactorService;
import com.example.collectb.identity.service.MfaNotEnrolledException;
import com.example.collectb.identity.service.MfaFactorService.Confirmation;
import com.example.collectb.identity.service.MfaFactorService.Enrollment;
import com.example.collectb.identity.service.MfaFactorService.Status;
import com.example.collectb.identity.service.MfaFactorService.Verification;
import com.example.collectb.identity.service.RoleAssignmentAdminService;

/**
 * The signed-in user's own authenticator app (M-01 of D-09). Self-service: the user is the one in the token, never one
 * named in the path or body, so there is no permission key. Turning the factor off and replacing the recovery codes
 * need a token issued after a second factor. Secrets and codes are in responses to the user who made the call and
 * nowhere else, are never cached, and are never logged.
 */
@RestController
public class MfaController {

	public record CodeRequest(String code) {
	}

	public record StatusResponse(boolean enrolled, String factorType, int recoveryCodesRemaining) {
	}

	/** The secret is shown once. */
	public record EnrollmentResponse(String secretBase32, String otpauthUri) {
	}

	/** The codes are shown once. */
	public record RecoveryCodesResponse(List<String> codes) {
	}

	public record ErrorResponse(String error, String message) {
	}

	private final MfaFactorService mfa;
	private final MfaStepUp stepUp;

	public MfaController(MfaFactorService mfa, MfaStepUp stepUp) {
		this.mfa = mfa;
		this.stepUp = stepUp;
	}

	@GetMapping("/api/v1/me/mfa")
	public StatusResponse status(Authentication authentication) {
		Status status = mfa.status(userId(authentication));
		return new StatusResponse(status.enrolled(), status.factorType(), status.recoveryCodesRemaining());
	}

	@PostMapping("/api/v1/me/mfa/totp/enrollment")
	public ResponseEntity<EnrollmentResponse> begin(Authentication authentication) {
		Enrollment enrollment = mfa.beginEnrollment(userId(authentication));
		return noStore(new EnrollmentResponse(enrollment.secretBase32(), enrollment.otpauthUri()));
	}

	@PostMapping("/api/v1/me/mfa/totp/enrollment/confirm")
	public ResponseEntity<?> confirm(Authentication authentication, @RequestBody CodeRequest request) {
		Confirmation confirmation = mfa.confirmEnrollment(userId(authentication), request.code());
		return switch (confirmation.result()) {
			case OK -> noStore(new RecoveryCodesResponse(confirmation.recoveryCodes()));
			case NOT_ENROLLED -> ResponseEntity.status(HttpStatus.CONFLICT)
					.body(new ErrorResponse("no_pending_enrollment", "Start enrollment first."));
			case INVALID, LOCKED -> rejected();
		};
	}

	@PostMapping("/api/v1/me/mfa/recovery-codes")
	public ResponseEntity<RecoveryCodesResponse> regenerate(Authentication authentication) {
		requireSecondFactor(authentication);
		return noStore(new RecoveryCodesResponse(mfa.regenerateRecoveryCodes(userId(authentication))));
	}

	@DeleteMapping("/api/v1/me/mfa/totp")
	public ResponseEntity<Void> disable(Authentication authentication) {
		requireSecondFactor(authentication);
		mfa.disable(userId(authentication));
		return ResponseEntity.noContent().build();
	}

	@ExceptionHandler(MfaAlreadyEnrolledException.class)
	ResponseEntity<ErrorResponse> alreadyEnrolled() {
		return ResponseEntity.status(HttpStatus.CONFLICT)
				.body(new ErrorResponse("already_enrolled", "An authenticator is already enrolled. Disable it first."));
	}

	@ExceptionHandler(MfaNotEnrolledException.class)
	ResponseEntity<ErrorResponse> notEnrolled() {
		return ResponseEntity.status(HttpStatus.CONFLICT).body(new ErrorResponse("not_enrolled", "No authenticator is enrolled."));
	}

	/** The same answer for a wrong code and a locked factor. */
	private static ResponseEntity<ErrorResponse> rejected() {
		return ResponseEntity.status(HttpStatus.BAD_REQUEST)
				.body(new ErrorResponse("code_not_accepted", "The code was not accepted. Check it, or try again later."));
	}

	private void requireSecondFactor(Authentication authentication) {
		if (!stepUp.isFresh(authentication)) {
			throw new AccessDeniedException("A second factor is required");
		}
	}

	private static UUID userId(Authentication authentication) {
		return RoleAssignmentAdminService.resolveActingUserId(authentication);
	}

	private static <T> ResponseEntity<T> noStore(T body) {
		return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
	}
}
