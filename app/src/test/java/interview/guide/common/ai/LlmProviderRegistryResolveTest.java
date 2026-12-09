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

    assertThat(registry.requireActive(ProviderKind.CHAT).apiKey()).isNull();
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
    }

    @Test
    @DisplayName("配置更新时间变化后重建客户端")
    void rebuildsAfterUpdate() {
      stubActiveChat();
      ChatClient before = registry.getPlainChatClient();
      // 同一 id，updated_at 变新，模拟用户在设置页改了模型
      LlmProviderEntity refreshed = row(7L, ProviderKind.CHAT, "cipher");
      refreshed.setUpdatedAt(LocalDateTime.of(2026, 12, 9, 11, 0));
      when(providerRepository.findById(7L)).thenReturn(Optional.of(refreshed));
      assertThat(registry.getPlainChatClient()).isNotSameAs(before);
    }

    @Test
    @DisplayName("reload 清空缓存")
    void reloadClearsCache() {
      stubActiveChat();
      ChatClient before = registry.getPlainChatClient();
      registry.reload();
      assertThat(registry.getPlainChatClient()).isNotSameAs(before);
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
