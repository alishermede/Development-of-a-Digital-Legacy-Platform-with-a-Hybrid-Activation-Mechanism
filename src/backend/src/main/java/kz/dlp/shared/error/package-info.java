/**
 * Errors as RFC 9457 problem details with a machine-readable {@code code} (contract, "Conventions").
 * Modules throw {@link kz.dlp.shared.error.ApiException}; one handler turns every error, including errors from the
 * security filters and the servlet container, into the same format.
 */
@NamedInterface("error")
package kz.dlp.shared.error;

import org.springframework.modulith.NamedInterface;
