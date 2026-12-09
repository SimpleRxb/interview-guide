package interview.guide.modules.llmprovider.service;

import interview.guide.common.config.LlmProviderProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("Provider API Key 加解密")
class ApiKeyEncryptionServiceTest {

  private final LlmProviderProperties properties = new LlmProviderProperties();
  private ApiKeyEncryptionService service;

  @BeforeEach
  void setUp() {
    properties.getSecurity().setApiKeyEncryptionKey("test-encryption-key");
    service = new ApiKeyEncryptionService(properties);
    service.init();
  }

  @Test
  @DisplayName("本地推理没有密文时返回 null 而不是抛异常")
  void decryptToleratesAbsentCiphertext() {
    assertThat(service.decrypt(null, null)).isNull();
    assertThat(service.decrypt("nonce", "")).isNull();
  }

  @Test
  @DisplayName("缺 nonce 时同样视为未配置密钥")
  void decryptToleratesAbsentNonce() {
    assertThat(service.decrypt(null, "cipher")).isNull();
    assertThat(service.decrypt("  ", "cipher")).isNull();
  }

  @Test
  @DisplayName("加解密往返仍然取回明文")
  void encryptThenDecryptReturnsPlainText() {
    ApiKeyEncryptionService.EncryptedValue encrypted = service.encrypt("sk-real");

    assertThat(service.decrypt(encrypted.nonce(), encrypted.ciphertext())).isEqualTo("sk-real");
  }
}
