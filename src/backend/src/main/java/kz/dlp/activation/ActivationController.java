package kz.dlp.activation;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import kz.dlp.contract.api.ActivationApi;
import kz.dlp.contract.model.ActivationSettings;
import kz.dlp.contract.model.ActivationSettingsResult;
import kz.dlp.contract.model.ActivationState;
import kz.dlp.contract.model.AuditEvent;
import kz.dlp.contract.model.ReauthRequest;
import kz.dlp.shared.error.ApiException;
import kz.dlp.shared.security.CurrentOwner;
import org.jspecify.annotations.Nullable;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

/**
 * The activation operations of the contract. Only the settings exist so far (DIP-39); the process itself comes with
 * DIP-43, and until then the security configuration denies its paths, so the other methods are never called.
 */
@RestController
class ActivationController implements ActivationApi {

    private final ActivationSettingsService settings;

    ActivationController(ActivationSettingsService settings) {
        this.settings = settings;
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
                BigDecimal.valueOf(ActivationSettingsService.totalSilenceDays(body.getCheckInIntervalDays())), false));
    }

    @Override
    public ResponseEntity<ActivationState> getActivationState() {
        throw notYet();
    }

    @Override
    public ResponseEntity<ActivationState> armActivation() {
        throw notYet();
    }

    @Override
    public ResponseEntity<ActivationState> ownerCheckIn() {
        throw notYet();
    }

    @Override
    public ResponseEntity<ActivationState> cancelActivation(ReauthRequest reauthRequest) {
        throw notYet();
    }

    @Override
    public ResponseEntity<List<AuditEvent>> listActivationHistory(@Nullable OffsetDateTime before, Integer limit) {
        throw notYet();
    }

    private static UnsupportedOperationException notYet() {
        return new UnsupportedOperationException("The activation process comes with DIP-43");
    }
}
