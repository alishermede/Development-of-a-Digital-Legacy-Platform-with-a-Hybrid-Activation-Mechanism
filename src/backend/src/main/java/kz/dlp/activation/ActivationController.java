package kz.dlp.activation;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import kz.dlp.contract.api.ActivationApi;
import kz.dlp.contract.model.ActivationSettings;
import kz.dlp.contract.model.ActivationSettingsResult;
import kz.dlp.contract.model.ActivationState;
import kz.dlp.contract.model.AuditEvent;
import kz.dlp.contract.model.ReadinessIssue;
import kz.dlp.contract.model.ReauthRequest;
import kz.dlp.shared.error.ApiException;
import kz.dlp.shared.security.CurrentOwner;
import org.jspecify.annotations.Nullable;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

/**
 * The activation operations of the contract: the settings (DIP-39) and the process (DIP-43). Business times are
 * returned in UTC.
 */
@RestController
class ActivationController implements ActivationApi {

    private final ActivationSettingsService settings;
    private final ActivationEngine engine;

    ActivationController(ActivationSettingsService settings, ActivationEngine engine) {
        this.settings = settings;
        this.engine = engine;
    }

    @Override
    public ResponseEntity<ActivationSettings> getActivationSettings() {
        ActivationSettingsStore.Settings saved = settings.settings(CurrentOwner.id());
        List<ActivationSettings.ChannelsEnum> channels = new ArrayList<>();
        if (saved.sms()) {
            channels.add(ActivationSettings.ChannelsEnum.SMS);
        }
        if (saved.telegram()) {
            channels.add(ActivationSettings.ChannelsEnum.TELEGRAM);
        }
        return ResponseEntity.ok(new ActivationSettings(saved.checkInIntervalDays(), saved.checkInTime(),
                saved.timeZone(), channels, saved.k(), saved.waitingPeriodDays()));
    }

    @Override
    public ResponseEntity<ActivationSettingsResult> updateActivationSettings(ActivationSettings body) {
        // Each channel at most once: the generated model is a list, so a repeated channel is refused here.
        if (new HashSet<>(body.getChannels()).size() != body.getChannels().size()) {
            throw ApiException.invalid("Invalid value: channels.");
        }
        settings.save(CurrentOwner.id(), new ActivationSettingsStore.Settings(body.getCheckInIntervalDays(),
                body.getCheckInTime(), body.getTimeZone(),
                body.getChannels().contains(ActivationSettings.ChannelsEnum.SMS),
                body.getChannels().contains(ActivationSettings.ChannelsEnum.TELEGRAM), body.getK(),
                body.getWaitingPeriodDays()));
        return ResponseEntity.ok(new ActivationSettingsResult(
                BigDecimal.valueOf(ActivationSettingsService.totalSilenceDays(body.getCheckInIntervalDays())),
                engine.view(CurrentOwner.id()).rekeyRequired()));
    }

    @Override
    public ResponseEntity<ActivationState> getActivationState() {
        return ResponseEntity.ok(state(engine.view(CurrentOwner.id())));
    }

    @Override
    public ResponseEntity<ActivationState> armActivation() {
        return ResponseEntity.ok(state(engine.arm(CurrentOwner.id())));
    }

    @Override
    public ResponseEntity<ActivationState> ownerCheckIn() {
        return ResponseEntity.ok(state(engine.checkIn(CurrentOwner.id())));
    }

    @Override
    public ResponseEntity<ActivationState> cancelActivation(ReauthRequest reauthRequest) {
        return ResponseEntity.ok(state(engine.cancel(CurrentOwner.id(), reauthRequest.getAuthKey())));
    }

    @Override
    public ResponseEntity<List<AuditEvent>> listActivationHistory(@Nullable OffsetDateTime before, Integer limit) {
        return ResponseEntity.ok(engine.history(CurrentOwner.id(), before == null ? null : before.toInstant(), limit)
                .stream().map(ActivationController::event).toList());
    }

    private static ActivationState state(ActivationEngine.View view) {
        List<ReadinessIssue> issues = view.issues().stream().map(issue -> {
            ReadinessIssue json = new ReadinessIssue(ReadinessIssue.CodeEnum.fromValue(issue.code()));
            json.setCapsuleId(issue.capsuleId());
            json.setPersonId(issue.personId());
            json.setChannel(issue.channel() == null ? null : ReadinessIssue.ChannelEnum.fromValue(issue.channel()));
            return json;
        }).toList();
        ActivationState state = new ActivationState(ActivationState.StateEnum.fromValue(view.state()), view.k(),
                view.confirmations(), view.deliveryFault(), view.rekeyRequired(), new ArrayList<>(issues));
        state.setStage(view.stage() == null ? null : ActivationState.StageEnum.fromValue(view.stage()));
        state.setActivationId(view.activationId());
        state.setLastCheckInAnsweredAt(utc(view.lastAnswerAt()));
        state.setNextCheckInAt(utc(view.nextCheckInAt()));
        state.setWaitingPeriodEndsAt(utc(view.waitingPeriodEndsAt()));
        state.setStartedBy(view.startedBy() == null ? null
                : ActivationState.StartedByEnum.fromValue(view.startedBy()));
        return state;
    }

    private static AuditEvent event(ActivationStore.Audit audit) {
        AuditEvent event = new AuditEvent(utc(audit.at()), audit.type());
        event.setFrom(audit.from());
        event.setTo(audit.to());
        event.setChannel(audit.channel() == null ? null : AuditEvent.ChannelEnum.fromValue(audit.channel()));
        event.setResult(audit.result() == null ? null : AuditEvent.ResultEnum.fromValue(audit.result()));
        event.setAttempt(audit.attempt());
        event.setPersonId(audit.personId());
        event.setCapsuleId(audit.capsuleId());
        return event;
    }

    private static @Nullable OffsetDateTime utc(@Nullable Instant instant) {
        return instant == null ? null : OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }
}
