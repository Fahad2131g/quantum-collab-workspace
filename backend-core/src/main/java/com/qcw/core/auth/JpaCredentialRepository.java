package com.qcw.core.auth;

import com.yubico.webauthn.CredentialRepository;
import com.yubico.webauthn.RegisteredCredential;
import com.yubico.webauthn.data.ByteArray;
import com.yubico.webauthn.data.PublicKeyCredentialDescriptor;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Component
public class JpaCredentialRepository implements CredentialRepository {

    private final UserRepository userRepository;
    private final UserPasskeyRepository passkeyRepository;

    public JpaCredentialRepository(
        UserRepository userRepository,
        UserPasskeyRepository passkeyRepository
    ) {
        this.userRepository = userRepository;
        this.passkeyRepository = passkeyRepository;
    }

    @Override
    public Set<PublicKeyCredentialDescriptor> getCredentialIdsForUsername(String email) {
        return userRepository.findByEmailIgnoreCase(email)
            .map(user -> passkeyRepository.findByUserId(user.getId()).stream()
                .map(pk -> {
                    try {
                        return PublicKeyCredentialDescriptor.builder()
                            .id(ByteArray.fromBase64Url(pk.getCredentialId()))
                            .build();
                    } catch (Exception e) {
                        throw new IllegalStateException("Corrupt credential ID in DB", e);
                    }
                })
                .collect(Collectors.toSet()))
            .orElse(Set.of());
    }

    @Override
    public Optional<ByteArray> getUserHandleForUsername(String email) {
        return userRepository.findByEmailIgnoreCase(email)
            .map(user -> new ByteArray(user.getId().toString().getBytes(StandardCharsets.UTF_8)));
    }

    @Override
    public Optional<String> getUsernameForUserHandle(ByteArray userHandle) {
        try {
            UUID userId = UUID.fromString(new String(userHandle.getBytes(), StandardCharsets.UTF_8));
            return userRepository.findById(userId).map(User::getEmail);
        } catch (Exception e) {
            return Optional.empty();
        }
    }

    @Override
    public Optional<RegisteredCredential> lookup(ByteArray credentialId, ByteArray userHandle) {
        String idStr = credentialId.getBase64Url();
        UUID handleUserId = UUID.fromString(new String(userHandle.getBytes(), StandardCharsets.UTF_8));
        return passkeyRepository.findByCredentialId(idStr)
            .filter(pk -> pk.getUserId().equals(handleUserId))
            .map(pk -> RegisteredCredential.builder()
                .credentialId(credentialId)
                .userHandle(userHandle)
                .publicKeyCose(new ByteArray(pk.getPublicKeyCose()))
                .signatureCount(pk.getSignCount())
                .build());
    }

    @Override
    public Set<RegisteredCredential> lookupAll(ByteArray credentialId) {
        String idStr = credentialId.getBase64Url();
        List<UserPasskey> matches = passkeyRepository.findByCredentialId(idStr).stream().toList();
        return matches.stream()
            .map(pk -> RegisteredCredential.builder()
                .credentialId(credentialId)
                .userHandle(new ByteArray(pk.getUserId().toString().getBytes(StandardCharsets.UTF_8)))
                .publicKeyCose(new ByteArray(pk.getPublicKeyCose()))
                .signatureCount(pk.getSignCount())
                .build())
            .collect(Collectors.toSet());
    }
}
