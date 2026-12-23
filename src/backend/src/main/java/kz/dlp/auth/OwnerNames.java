package kz.dlp.auth;

import java.util.UUID;
import java.util.regex.Pattern;
import kz.dlp.shared.error.ApiException;
import kz.dlp.shared.text.Names;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The owner's name, which invited persons see in the bot and the Mini App (contract {@code OwnerName}, FR-INV-04).
 * Letters of any alphabet, spaces, dots, hyphens and apostrophes; it starts with a letter and ends with a letter or a
 * dot. No digits and no links: the name goes into messages to people who do not know the service yet, so it must not
 * be usable to send them anywhere.
 */
@Service
class OwnerNames {

    static final Pattern NAME = Pattern.compile("\\p{L}([\\p{L}\\p{M} .'’-]{0,58}[\\p{L}\\p{M}.])?");

    private final OwnerRepository owners;

    OwnerNames(OwnerRepository owners) {
        this.owners = owners;
    }

    @Transactional
    Owner rename(UUID ownerId, String name) {
        // The letter rule already excludes control characters; the shared rule keeps them out if it ever widens.
        if (!NAME.matcher(name).matches() || Names.hasControlCharacters(name)) {
            throw ApiException.invalid("Invalid value: name.");
        }
        owners.updateName(ownerId, name);
        return owners.findById(ownerId).orElseThrow(ApiException::unauthenticated);
    }
}
