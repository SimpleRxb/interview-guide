package interview.guide.common.ai;

import interview.guide.common.exception.BusinessException;
import interview.guide.common.exception.ErrorCode;
import interview.guide.modules.llmprovider.model.ChatConfig;
import interview.guide.modules.llmprovider.model.KindConfigCodec;
import interview.guide.modules.llmprovider.model.LlmActiveBindingEntity;
import interview.guide.modules.llmprovider.model.LlmProviderEntity;
import interview.guide.modules.llmprovider.model.ProviderCode;
import interview.guide.modules.llmprovider.model.ProviderKind;
import interview.guide.modules.llmprovider.repository.LlmActiveBindingRepository;
import interview.guide.modules.llmprovider.repository.LlmProviderRepository;
import interview.guide.modules.llmprovider.service.ApiKeyEncryptionService;
import java.time.LocalDateTime;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.ai.chat.client.ChatClient;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("按激活指针解析模型配置")
class LlmProviderRegistryResolveTest {

  @Mock
  private LlmProviderRepository providerRepository;

  @Mock
  private LlmActiveBindingRepository bindingRepository;

  @Mock
  private ApiKeyEncryptionService encryptionService;

  private LlmProviderRegistry registry;

  @BeforeEach
  void setUp() {
    // properties 传 null：advisors 配置只影响 ChatClient 挂载的 Advisor，null 时按禁用处理。
    registry = new LlmProviderRegistry(null, providerRepository, bindingRepository,
        encryptionService, new KindConfigCodec(new ObjectMapper()), null, null, null);
  }

  private LlmActiveBindingEntity binding(ProviderKind kind, Long id) {
    LlmActiveBindingEntity entity = new LlmActiveBindingEntity();
    entity.setKind(kind);
    entity.setBindingId(id);
    return entity;
  }

  private LlmProviderEntity row(Long id, ProviderKind kind, String apiKeyCiphertext) {
    LlmProviderEntity entity = new LlmProviderEntity();
    entity.setId(id);
    entity.setKind(kind);
    entity.setProvider(ProviderCode.DASHSCOPE);
    entity.setName(kind.label() + "接入点");
    entity.setBaseUrl("https://dashscope.aliyuncs.com/compatible-mode/v1");
    entity.setApiKeyCiphertext(apiKeyCiphertext);
    entity.setApiKeyNonce(apiKeyCiphertext == null ? null : "nonce");
    entity.setConfig("""
        {"model":"qwen4-max","temperature":0.2}""");
    entity.setUpdatedAt(LocalDateTime.of(2026, 12, 9, 10, 0));
    return entity;
  }

  @Nested
  @DisplayName("未配置时的判定")
  class NotConfigured {

    @Test
    @DisplayName("指针行不存在")
    void missingPointerRow() {
      when(bindingRepository.findByKind(ProviderKind.CHAT)).thenReturn(Optional.empty());
      assertThatThrownBy(() -> registry.requireActive(ProviderKind.CHAT))
          .isInstanceOf(BusinessException.class)
          .extracting(e -> ((BusinessException) e).getCode())
          .isEqualTo(ErrorCode.AI_NOT_CONFIGURED.getCode());
    }

    @Test
    @DisplayName("指针行存在但 binding_id 为空")
    void pointerRowWithNullBinding() {
      when(bindingRepository.findByKind(ProviderKind.CHAT))
          .thenReturn(Optional.of(binding(ProviderKind.CHAT, null)));
      assertThat(registry.findActive(ProviderKind.CHAT)).isEmpty();
    }

    @Test
    @DisplayName("指针悬垂：目标行已删除")
    void danglingPointer() {
      when(bindingRepository.findByKind(ProviderKind.CHAT))
          .thenReturn(Optional.of(binding(ProviderKind.CHAT, 7L)));
      when(providerRepository.findById(7L)).thenReturn(Optional.empty());
      assertThat(registry.findActive(ProviderKind.CHAT)).isEmpty();
    }

    @Test
    @DisplayName("目标行的 kind 与指针不一致")
    void kindMismatch() {
      when(bindingRepository.findByKind(ProviderKind.CHAT))
          .thenReturn(Optional.of(binding(ProviderKind.CHAT, 7L)));
      when(providerRepository.findById(7L))
          .thenReturn(Optional.of(row(7L, ProviderKind.EMBEDDING, "cipher")));
      assertThat(registry.findActive(ProviderKind.CHAT)).isEmpty();
    }

    @Test
    @DisplayName("需要 key 的厂商密文为空")
    void requiredKeyMissing() {
      when(bindingRepository.findByKind(ProviderKind.CHAT))
          .thenReturn(Optional.of(binding(ProviderKind.CHAT, 7L)));
      when(providerRepository.findById(7L))
          .thenReturn(Optional.of(row(7L, ProviderKind.CHAT, null)));
      when(encryptionService.decrypt(null, null)).thenReturn(null);
      assertThat(registry.findActive(ProviderKind.CHAT)).isEmpty();
    }

    @Test
    @DisplayName("错误信息带上是哪个服务没配")
    void messageNamesTheKind() {
      when(bindingRepository.findByKind(ProviderKind.ASR)).thenReturn(Optional.empty());
      assertThatThrownBy(() -> registry.requireActive(ProviderKind.ASR))
          .hasMessageContaining("语音识别")
          .hasMessageContaining("设置页");
    }
  }

  @Test
  @DisplayName("配置完整时解析出厂商、地址、明文 key 与类型参数")
  void resolvesFullConfig() {
    when(bindingRepository.findByKind(ProviderKind.CHAT))
        .thenReturn(Optional.of(binding(ProviderKind.CHAT, 7L)));
    when(providerRepository.findById(7L))
        .thenReturn(Optional.of(row(7L, ProviderKind.CHAT, "cipher")));
    when(encryptionService.decrypt("nonce", "cipher")).thenReturn("sk-real");

    LlmProviderRegistry.ResolvedConfig resolved = registry.requireActive(ProviderKind.CHAT);

    assertThat(resolved.id()).isEqualTo(7L);
    assertThat(resolved.provider()).isEqualTo(ProviderCode.DASHSCOPE);
    assertThat(resolved.apiKey()).isEqualTo("sk-real");
    assertThat(resolved.config()).isEqualTo(new ChatConfig("qwen4-max", 0.2));
  }

  @Test
  @DisplayName("本地推理厂商允许无 key")
  void localProviderNeedsNoKey() {
    LlmProviderEntity row = row(8L, ProviderKind.CHAT, null);
    row.setProvider(ProviderCode.LMSTUDIO);
    when(bindingRepository.findByKind(ProviderKind.CHAT))
        .thenReturn(Optional.of(binding(ProviderKind.CHAT, 8L)));
    when(providerRepository.findById(8L)).thenReturn(Optional.of(row));

    // 不是 null：null 会在 BearerTokenCredential.create 处 NPE，也不该是空串
    assertThat(registry.requireActive(ProviderKind.CHAT).apiKey())
        .isEqualTo(LlmProviderRegistry.KEYLESS_API_KEY);
  }

  @Nested
  @DisplayName("行级可用性判据")
  class UsablePredicate {

    @Test
    @DisplayName("必填 key 的厂商密文被清空后解析不出来，与 findActive 同口径")
    void rejectsRowWithoutCredential() {
      LlmProviderEntity row = row(7L, ProviderKind.CHAT, null);

      assertThat(registry.resolveIfUsable(ProviderKind.CHAT, row)).isEmpty();
    }

    @Test
    @DisplayName("免 key 的本地厂商同一行仍解析得出来")
    void acceptsKeylessLocalRow() {
      LlmProviderEntity row = row(8L, ProviderKind.CHAT, null);
      row.setProvider(ProviderCode.LMSTUDIO);

      assertThat(registry.resolveIfUsable(ProviderKind.CHAT, row))
          .get()
          .extracting(LlmProviderRegistry.ResolvedConfig::apiKey)
          .isEqualTo(LlmProviderRegistry.KEYLESS_API_KEY);
    }

    @Test
    @DisplayName("kind 不一致或地址为空都不算可用")
    void rejectsKindMismatchAndBlankUrl() {
      assertThat(registry.resolveIfUsable(ProviderKind.TTS, row(7L, ProviderKind.CHAT, "cipher")))
          .isEmpty();
      LlmProviderEntity noUrl = row(7L, ProviderKind.CHAT, "cipher");
      noUrl.setBaseUrl("  ");
      assertThat(registry.resolveIfUsable(ProviderKind.CHAT, noUrl)).isEmpty();
    }
  }

  @Nested
  @DisplayName("免 key 的本地厂商")
  class KeylessProvider {

    private void stubKeylessLmStudio() {
      LlmProviderEntity row = row(8L, ProviderKind.CHAT, null);
      row.setProvider(ProviderCode.LMSTUDIO);
      row.setBaseUrl("http://localhost:1234/v1");
      when(bindingRepository.findByKind(ProviderKind.CHAT))
          .thenReturn(Optional.of(binding(ProviderKind.CHAT, 8L)));
      when(providerRepository.findById(8L)).thenReturn(Optional.of(row));
    }

    @Test
    @DisplayName("解析出的 apiKey 非空，不会把 null 交给 SDK 凭证")
    void resolvedApiKeyIsNeverNull() {
      stubKeylessLmStudio();

      LlmProviderRegistry.ResolvedConfig resolved = registry.requireActive(ProviderKind.CHAT);

      assertThat(resolved.apiKey()).isNotBlank();
      assertThat(resolved.apiKey()).doesNotContain("null");
    }

    @Test
    @DisplayName("首次取 ChatClient 直接构建成功，而不是 NullPointerException")
    void buildsClientForKeylessRow() {
      stubKeylessLmStudio();

      assertThat(registry.getPlainChatClient()).isNotNull();
    }
  }

  @Test
  @DisplayName("toString 不泄露明文密钥")
  void toStringMasksApiKey() {
    when(bindingRepository.findByKind(ProviderKind.CHAT))
        .thenReturn(Optional.of(binding(ProviderKind.CHAT, 7L)));
    when(providerRepository.findById(7L))
        .thenReturn(Optional.of(row(7L, ProviderKind.CHAT, "cipher")));
    when(encryptionService.decrypt("nonce", "cipher")).thenReturn("sk-super-secret");

    String text = registry.requireActive(ProviderKind.CHAT).toString();

    assertThat(text).doesNotContain("sk-super-secret");
    assertThat(text).contains("7").contains("qwen4-max");
  }

  @Nested
  @DisplayName("客户端缓存")
  class ClientCache {

    @Test
    @DisplayName("同一配置重复取用命中缓存，不重建 ChatClient")
    void reusesCachedClient() {
      stubActiveChat();
      ChatClient first = registry.getPlainChatClient();
      ChatClient second = registry.getPlainChatClient();
      assertThat(first).isSameAs(second);
      // 命中客户端缓存时不得再走数据库：一次指针读 + 一次行读，绝不应第二次 SELECT 行
      verify(providerRepository, times(1)).findById(7L);
    }

    @Test
    @DisplayName("指针更新时间变化后重新解析生效行")
    void rereadsRowWhenPointerChanges() {
      stubActiveChat();
      registry.getPlainChatClient();
      registry.getPlainChatClient();
      verify(providerRepository, times(1)).findById(7L);

      LlmActiveBindingEntity reactivated = binding(ProviderKind.CHAT, 7L);
      reactivated.setUpdatedAt(LocalDateTime.of(2026, 12, 9, 12, 0));
      when(bindingRepository.findByKind(ProviderKind.CHAT)).thenReturn(Optional.of(reactivated));

      registry.getPlainChatClient();
      verify(providerRepository, times(2)).findById(7L);
    }

    @Test
    @DisplayName("配置更新时间变化后重建客户端")
    void rebuildsAfterUpdate() {
      stubActiveChat();
      ChatClient before = registry.getPlainChatClient();
      // 同一 id，updated_at 变新，模拟用户在设置页改了模型。
      // 行内编辑不动激活指针，所以解析缓存的失效时机是写操作提交后的 reload()。
      LlmProviderEntity refreshed = row(7L, ProviderKind.CHAT, "cipher");
      refreshed.setUpdatedAt(LocalDateTime.of(2026, 12, 9, 11, 0));
      when(providerRepository.findById(7L)).thenReturn(Optional.of(refreshed));
      registry.reload();

      assertThat(registry.getPlainChatClient()).isNotSameAs(before);
      verify(providerRepository, times(2)).findById(7L);
    }

    @Test
    @DisplayName("reload 清空缓存")
    void reloadClearsCache() {
      stubActiveChat();
      ChatClient before = registry.getPlainChatClient();
      registry.reload();
      assertThat(registry.getPlainChatClient()).isNotSameAs(before);
      // reload 同时作废解析缓存，否则改完配置仍会命中旧的 baseUrl/key
      verify(providerRepository, times(2)).findById(7L);
    }

    private void stubActiveChat() {
      when(bindingRepository.findByKind(ProviderKind.CHAT))
          .thenReturn(Optional.of(binding(ProviderKind.CHAT, 7L)));
      when(providerRepository.findById(7L))
          .thenReturn(Optional.of(row(7L, ProviderKind.CHAT, "cipher")));
      when(encryptionService.decrypt("nonce", "cipher")).thenReturn("sk-real");
    }
  }
}
