package com.qcw.core.audit;

import com.qcw.core.security.crypto.CryptoService;
import org.springframework.stereotype.Service;

@Service
public class ClassicalBatchSigner implements BatchSigner {

    private final CryptoService cryptoService;

    public ClassicalBatchSigner(CryptoService cryptoService) {
        this.cryptoService = cryptoService;
    }

    @Override
    public String signBatch(String batchRootHash) {
        return "CLASSICAL-SHA256:" + cryptoService.sha256Hex("QCW-BATCH:" + batchRootHash);
    }

    @Override
    public String getAlgorithm() {
        return "SHA256-PLACEHOLDER (ML-DSA in FYP-2)";
    }
}
