package kz.dlp.auth;

import kz.dlp.contract.model.KdfParams;
import kz.dlp.shared.error.ApiException;

/** Argon2id parameters and salt of the browser (contract {@code KdfParams}); the server only stores them. */
record Kdf(String algorithm, int opsLimit, long memLimitBytes, byte[] salt) {

    static final String ARGON2ID13 = "argon2id13";
    /** What the web application uses (crypto core {@code DEFAULT_KDF_PARAMS}); prelogin answers it for unknown addresses. */
    static final int DEFAULT_OPS_LIMIT = 3;
    static final int DEFAULT_MEM_LIMIT_BYTES = 64 * 1024 * 1024;

    /** From a request; the schema has checked the algorithm and the minimums, the salt length is checked here. */
    static Kdf from(KdfParams params) {
        if (params.getSalt().length != FakeAnswers.SALT_BYTES) {
            throw ApiException.invalid("Invalid value: kdf.salt.");
        }
        return new Kdf(params.getAlgorithm().getValue(), params.getOpsLimit(), params.getMemLimitBytes(),
                params.getSalt());
    }

    static Kdf defaults(byte[] salt) {
        return new Kdf(ARGON2ID13, DEFAULT_OPS_LIMIT, DEFAULT_MEM_LIMIT_BYTES, salt);
    }

    KdfParams toContract() {
        return new KdfParams(KdfParams.AlgorithmEnum.fromValue(algorithm), opsLimit, Math.toIntExact(memLimitBytes),
                salt);
    }
}
