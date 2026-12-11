/**
 * Two clocks (ADR 0003): {@link kz.dlp.shared.clock.BusinessClock} for the activation process, accelerated in the
 * {@code demo} profile, and {@link kz.dlp.shared.clock.SecurityClock} for everything about security, never
 * accelerated. Code reads time only through these types; {@code ClockRuleTests} forbids the system clock elsewhere.
 */
@NamedInterface("clock")
package kz.dlp.shared.clock;

import org.springframework.modulith.NamedInterface;
