package interview.guide.modules.llmprovider.service;

import interview.guide.common.ai.LlmProviderRegistry;
import interview.guide.common.exception.BusinessException;
import interview.guide.common.exception.ErrorCode;
import interview.guide.modules.llmprovider.dto.ActivateRequest;
import interview.guide.modules.llmprovider.dto.AiStatusResponse;
import interview.guide.modules.llmprovider.dto.SaveProviderConfigRequest;
import interview.guide.modules.llmprovider.dto.UpdateProviderConfigRequest;
import interview.guide.modules.llmprovider.model.ChatConfig;
import interview.guide.modules.llmprovider.model.KindConfigCodec;
import interview.guide.modules.llmprovider.model.LlmActiveBindingEntity;
import interview.guide.modules.llmprovider.model.LlmProviderEntity;
import interview.guide.modules.llmprovider.model.ProviderCode;
import interview.guide.modules.llmprovider.model.ProviderKind;
import interview.guide.modules.llmprovider.repository.LlmActiveBindingRepository;
import interview.guide.modules.llmprovider.repository.LlmProviderRepository;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("模型接入点配置管理")
class LlmProviderConfigServiceTest {

  @Mock private LlmProviderRepository providerRepository;
  @Mock private LlmActiveBindingRepository bindingRepository;
  @Mock private ApiKeyEncryptionService encryptionService;
  @Mock private LlmProviderRegistry registry;

  private final KindConfigCodec codec = new KindConfigCodec(new ObjectMapper());
  private LlmProviderConfigService service;

  @BeforeEach
  void setUp() {
    service = new LlmProviderConfigService(providerRepository, bindingRepository,
        encryptionService, codec, registry, new ObjectMapper());
  }

  private ApiKeyEncryptionService.EncryptedValue encrypted() {
    return new ApiKeyEncryptionService.EncryptedValue("cipher", "nonce");
  }

  private Map<String, Object> chatConfigJson() {
    return Map.of("model", "qwen4-max", "temperature", 0.2);
  }

  private Map<String, Object> asrConfigJson() {
    return Map.of("url", "wss://realtime", "model", "qwen3-asr-flash-realtime",
        "language", "zh", "format", "pcm", "sampleRate", 16000,
        "enableTurnDetection", true, "turnDetectionType", "server_vad",
        "turnDetectionThreshold", 0.0, "turnDetectionSilenceDurationMs", 2000);
  }

  @Nested
  @DisplayName("新建接入点")
  class Create {

    @Test
    @DisplayName("同类型下重名被拒")
    void rejectsDuplicateNameWithinKind() {
      when(providerRepository.existsByKindAndName(ProviderKind.CHAT, "百炼"))
          .thenReturn(true);
      SaveProviderConfigRequest request = new SaveProviderConfigRequest(ProviderKind.CHAT,
          ProviderCode.DASHSCOPE, "百炼",
          "https://dashscope.aliyuncs.com/compatible-mode/v1", "sk-1", chatConfigJson());

      assertThatThrownBy(() -> service.saveConfig(request))
          .isInstanceOf(BusinessException.class)
          .hasMessageContaining("百炼");
    }

    @Test
    @DisplayName("不同类型允许同名")
    void sameNameAcrossKindsIsAllowed() {
      when(providerRepository.existsByKindAndName(any(), any())).thenReturn(false);
      when(encryptionService.encrypt("sk-1")).thenReturn(encrypted());

      service.saveConfig(new SaveProviderConfigRequest(ProviderKind.ASR,
          ProviderCode.DASHSCOPE, "百炼",
          "https://dashscope.aliyuncs.com/compatible-mode/v1", "sk-1", asrConfigJson()));

      ArgumentCaptor<LlmProviderEntity> captor = ArgumentCaptor.forClass(LlmProviderEntity.class);
      verify(providerRepository).save(captor.capture());
      assertThat(captor.getValue().getKind()).isEqualTo(ProviderKind.ASR);
      assertThat(captor.getValue().getName()).isEqualTo("百炼");
    }

    @Test
    @DisplayName("向量类型的维度只接受 vector_store 的 1024")
    void rejectsForeignEmbeddingDimensions() {
      when(providerRepository.existsByKindAndName(any(), any())).thenReturn(false);
      when(encryptionService.encrypt("sk-1")).thenReturn(encrypted());

      assertThatThrownBy(() -> service.saveConfig(new SaveProviderConfigRequest(
          ProviderKind.EMBEDDING, ProviderCode.DASHSCOPE, "向量",
          "https://dashscope.aliyuncs.com/compatible-mode/v1", "sk-1",
          Map.of("model", "text-embedding-v3", "dimensions", 1536))))
          .isInstanceOf(BusinessException.class)
          .hasMessageContaining("1024");
      verify(providerRepository, never()).save(any());
    }

    @Test
    @DisplayName("厂商不支持该类型时拒绝")
    void rejectsUnsupportedKind() {
      assertThatThrownBy(() -> service.saveConfig(new SaveProviderConfigRequest(
          ProviderKind.ASR, ProviderCode.DEEPSEEK, "ds 语音", "https://api.deepseek.com",
          "sk-1", asrConfigJson())))
          .isInstanceOf(BusinessException.class)
          .hasMessageContaining("不支持");
    }

    @Test
    @DisplayName("免 key 厂商不强制填 apiKey")
    void acceptsBlankApiKeyForLocalProvider() {
      when(providerRepository.existsByKindAndName(any(), any())).thenReturn(false);

      service.saveConfig(new SaveProviderConfigRequest(ProviderKind.CHAT,
          ProviderCode.LMSTUDIO, "本地", "http://localhost:1234/v1", "  ", chatConfigJson()));

      verify(encryptionService, never()).encrypt(any());
      ArgumentCaptor<LlmProviderEntity> captor = ArgumentCaptor.forClass(LlmProviderEntity.class);
      verify(providerRepository).save(captor.capture());
      assertThat(captor.getValue().getApiKeyCiphertext()).isNull();
    }

    @Test
    @DisplayName("必填 key 的厂商不给 key 时拒绝")
    void rejectsBlankApiKeyForKeyRequiringProvider() {
      when(providerRepository.existsByKindAndName(any(), any())).thenReturn(false);

      assertThatThrownBy(() -> service.saveConfig(new SaveProviderConfigRequest(ProviderKind.CHAT,
          ProviderCode.DASHSCOPE, "百炼", "https://dashscope.aliyuncs.com/compatible-mode/v1",
          "  ", chatConfigJson())))
          .isInstanceOf(BusinessException.class)
          .hasMessageContaining("API Key");
      verify(providerRepository, never()).save(any());
    }

    @Test
    @DisplayName("配置按兄弟类型的字段判据落型，错配不会静默存成空对象")
    void rejectsConfigOfAnotherKind() {
      when(providerRepository.existsByKindAndName(any(), any())).thenReturn(false);

      assertThatThrownBy(() -> service.saveConfig(new SaveProviderConfigRequest(
          ProviderKind.TTS, ProviderCode.DASHSCOPE, "语音合成",
          "https://dashscope.aliyuncs.com/compatible-mode/v1", "sk-1", chatConfigJson())))
          .isInstanceOf(BusinessException.class)
          .hasMessageContaining("不匹配");
    }
  }

  @Nested
  @DisplayName("更新接入点")
  class Update {

    @Test
    @DisplayName("apiKey 传空串表示清除已保存的 key")
    void blankApiKeyClearsCredential() {
      LlmProviderEntity row = row(9L, ProviderKind.CHAT);
      when(providerRepository.findById(9L)).thenReturn(Optional.of(row));

      service.updateConfig(9L, new UpdateProviderConfigRequest(null, null, "", null));

      assertThat(row.getApiKeyCiphertext()).isNull();
      assertThat(row.getApiKeyNonce()).isNull();
      verify(encryptionService, never()).encrypt(any());
    }

    @Test
    @DisplayName("apiKey 为 null 时保留原密文")
    void nullApiKeyKeepsCredential() {
      LlmProviderEntity row = row(9L, ProviderKind.CHAT);
      when(providerRepository.findById(9L)).thenReturn(Optional.of(row));

      service.updateConfig(9L, new UpdateProviderConfigRequest("新名字", null, null, null));

      assertThat(row.getApiKeyCiphertext()).isEqualTo("cipher");
      assertThat(row.getName()).isEqualTo("新名字");
    }

    @Test
    @DisplayName("改名撞同类型已有名称时拒绝")
    void rejectsDuplicateNameAfterRename() {
      when(providerRepository.findById(9L)).thenReturn(Optional.of(row(9L, ProviderKind.CHAT)));
      when(providerRepository.existsByKindAndName(ProviderKind.CHAT, "占用中")).thenReturn(true);

      assertThatThrownBy(() -> service.updateConfig(9L,
          new UpdateProviderConfigRequest("占用中", null, null, null)))
          .isInstanceOf(BusinessException.class)
          .hasMessageContaining("占用中");
      verify(providerRepository, never()).save(any());
    }
  }

  @Nested
  @DisplayName("读取")
  class Read {

    @Test
    @DisplayName("列表按激活指针标注 active，并掩码密钥")
    void marksActiveAndMasksKey() {
      LlmProviderEntity row = row(9L, ProviderKind.CHAT);
      when(providerRepository.findAllByOrderByKindAscNameAsc()).thenReturn(List.of(row));
      when(bindingRepository.findAll())
          .thenReturn(List.of(pointer(ProviderKind.CHAT, 9L)));
      when(encryptionService.decrypt("nonce", "cipher")).thenReturn("sk-1234567890");

      var dto = service.listConfigs().get(0);

      assertThat(dto.active()).isTrue();
      assertThat(dto.maskedApiKey()).isEqualTo("sk-***890");
      assertThat(dto.config()).isEqualTo(new ChatConfig("qwen4-max", 0.2));
    }

    @Test
    @DisplayName("读取不存在的 id 报 PROVIDER_NOT_FOUND")
    void unknownIdThrows() {
      when(providerRepository.findById(42L)).thenReturn(Optional.empty());

      assertThatThrownBy(() -> service.getConfig(42L))
          .isInstanceOf(BusinessException.class)
          .hasFieldOrPropertyWithValue("code", ErrorCode.PROVIDER_NOT_FOUND.getCode());
    }
  }

  @Nested
  @DisplayName("启用切换")
  class Activate {

    @Test
    @DisplayName("指针换到新行")
    void movesPointer() {
      LlmProviderEntity target = row(9L, ProviderKind.CHAT);
      when(providerRepository.findById(9L)).thenReturn(Optional.of(target));
      when(registry.resolveIfUsable(eq(ProviderKind.CHAT), any()))
          .thenReturn(Optional.of(resolved(target)));

      service.activate(new ActivateRequest(ProviderKind.CHAT, 9L));

      ArgumentCaptor<LlmActiveBindingEntity> captor =
          ArgumentCaptor.forClass(LlmActiveBindingEntity.class);
      verify(bindingRepository).save(captor.capture());
      assertThat(captor.getValue().getBindingId()).isEqualTo(9L);
      verify(registry).reload();
    }

    @Test
    @DisplayName("指向不存在或类型不符的行被拒")
    void rejectsMismatchedTarget() {
      when(providerRepository.findById(9L))
          .thenReturn(Optional.of(row(9L, ProviderKind.TTS)));

      assertThatThrownBy(() -> service.activate(new ActivateRequest(ProviderKind.CHAT, 9L)))
          .isInstanceOf(BusinessException.class);
      verify(bindingRepository, never()).save(any());
    }

    @Test
    @DisplayName("传 null 表示取消启用")
    void clearsPointer() {
      LlmActiveBindingEntity pointer = pointer(ProviderKind.CHAT, 9L);
      when(bindingRepository.findByKind(ProviderKind.CHAT)).thenReturn(Optional.of(pointer));

      service.activate(new ActivateRequest(ProviderKind.CHAT, null));

      assertThat(pointer.getBindingId()).isNull();
      verify(bindingRepository).save(pointer);
    }
  }

  @Nested
  @DisplayName("删除")
  class Delete {

    @Test
    @DisplayName("删除生效行时同事务置空指针，不阻止删除")
    void deletingActiveRowClearsPointer() {
      LlmProviderEntity row = row(9L, ProviderKind.CHAT);
      when(providerRepository.findById(9L)).thenReturn(Optional.of(row));
      when(bindingRepository.clearByBindingId(eq(9L), any(LocalDateTime.class))).thenReturn(1);

      service.deleteConfig(9L);

      verify(bindingRepository).clearByBindingId(eq(9L), any(LocalDateTime.class));
      verify(providerRepository).delete(row);
      verify(registry).reload();
    }

    @Test
    @DisplayName("删除不存在的行报业务错误")
    void deletingUnknownRowThrows() {
      when(providerRepository.findById(9L)).thenReturn(Optional.empty());
      assertThatThrownBy(() -> service.deleteConfig(9L))
          .isInstanceOf(BusinessException.class)
          .hasFieldOrPropertyWithValue("code", ErrorCode.PROVIDER_NOT_FOUND.getCode());
    }
  }

  @Nested
  @DisplayName("状态预检")
  class Status {

    @Test
    @DisplayName("status 直接复用 registry 的解析结果，避免两处判据")
    void mirrorsRegistryResolution() {
      when(registry.findActive(ProviderKind.CHAT))
          .thenReturn(Optional.of(new LlmProviderRegistry.ResolvedConfig(1L,
              ProviderCode.DASHSCOPE, "百炼对话",
              "https://dashscope.aliyuncs.com/compatible-mode/v1", "sk-1",
              new ChatConfig("qwen4-max", 0.2), LocalDateTime.now())));
      when(registry.findActive(ProviderKind.EMBEDDING)).thenReturn(Optional.empty());
      when(registry.findActive(ProviderKind.ASR)).thenReturn(Optional.empty());
      when(registry.findActive(ProviderKind.TTS)).thenReturn(Optional.empty());

      AiStatusResponse status = service.status();

      assertThat(status.chat().configured()).isTrue();
      assertThat(status.chat().name()).isEqualTo("百炼对话");
      assertThat(status.chat().model()).isEqualTo("qwen4-max");
      assertThat(status.embedding().configured()).isFalse();
      assertThat(status.asr().configured()).isFalse();
      assertThat(status.tts().configured()).isFalse();
    }
  }

  @Nested
  @DisplayName("启用前校验目标行可解析")
  class ActivateUsability {

    @Test
    @DisplayName("目标行缺凭据不可解析时拒绝启用，不留下 active=true 而 status=false 的矛盾")
    void rejectsUnresolvableTarget() {
      LlmProviderEntity row = row(9L, ProviderKind.CHAT);
      row.setApiKeyCiphertext(null);
      row.setApiKeyNonce(null);
      when(providerRepository.findById(9L)).thenReturn(Optional.of(row));
      // registry mock 未打桩时 resolveIfUsable 返回 Optional.empty()，等价于该行解析不出配置

      assertThatThrownBy(() -> service.activate(new ActivateRequest(ProviderKind.CHAT, 9L)))
          .isInstanceOf(BusinessException.class)
          .hasMessageContaining("配置不完整");
      verify(bindingRepository, never()).save(any());
    }
  }

  @Nested
  @DisplayName("事务提交后才刷新缓存")
  class ReloadTiming {

    @AfterEach
    void clearSynchronization() {
      if (TransactionSynchronizationManager.isSynchronizationActive()) {
        TransactionSynchronizationManager.clearSynchronization();
      }
    }

    @Test
    @DisplayName("事务进行中保存配置只注册回调，不立刻 reload")
    void registersSynchronizationInsteadOfReloading() {
      stubSaveHappyPath();
      TransactionSynchronizationManager.initSynchronization();

      service.saveConfig(chatSaveRequest());

      assertThat(TransactionSynchronizationManager.getSynchronizations()).hasSize(1);
      verify(registry, never()).reload();
    }

    @Test
    @DisplayName("提交回调触发一次 reload")
    void reloadsOnceAfterCommit() {
      stubSaveHappyPath();
      TransactionSynchronizationManager.initSynchronization();

      service.saveConfig(chatSaveRequest());
      fireAfterCommit();

      verify(registry, times(1)).reload();
    }

    @Test
    @DisplayName("回滚时不 reload，未提交的配置不会刷新缓存")
    void doesNotReloadOnRollback() {
      stubSaveHappyPath();
      TransactionSynchronizationManager.initSynchronization();

      service.saveConfig(chatSaveRequest());
      TransactionSynchronizationManager.getSynchronizations()
          .forEach(sync -> sync.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK));

      verify(registry, never()).reload();
    }

    @Test
    @DisplayName("四个写方法都在事务里注册回调，提交后各自 reload 一次")
    void everyWritePathDefersUntilCommit() {
      stubSaveHappyPath();
      when(providerRepository.findById(9L)).thenReturn(Optional.of(row(9L, ProviderKind.CHAT)));
      when(bindingRepository.clearByBindingId(eq(9L), any(LocalDateTime.class))).thenReturn(1);
      TransactionSynchronizationManager.initSynchronization();

      service.saveConfig(chatSaveRequest());
      service.updateConfig(9L, new UpdateProviderConfigRequest("新名字", null, null, null));
      service.activate(new ActivateRequest(ProviderKind.CHAT, null));
      service.deleteConfig(9L);

      assertThat(TransactionSynchronizationManager.getSynchronizations()).hasSize(4);
      verify(registry, never()).reload();
      fireAfterCommit();
      verify(registry, times(4)).reload();
    }

    private void fireAfterCommit() {
      TransactionSynchronizationManager.getSynchronizations()
          .forEach(TransactionSynchronization::afterCommit);
    }
  }

  @Nested
  @DisplayName("连通性探测的鉴权头")
  class ConnectivityHeader {

    @Test
    @DisplayName("免 key 厂商不会把字面量 null 当作 token 发出去")
    void keylessProbeUsesPlaceholderInsteadOfNull() {
      assertThat(LlmProviderConfigService.authorizationHeader(null))
          .isEqualTo("Bearer not-required");
      assertThat(LlmProviderConfigService.authorizationHeader("   "))
          .isEqualTo("Bearer not-required");
      assertThat(LlmProviderConfigService.authorizationHeader("sk-real"))
          .isEqualTo("Bearer sk-real");
    }
  }

  @Nested
  @DisplayName("厂商目录")
  class Catalog {

    @Test
    @DisplayName("catalog 透出厂商模板与默认模型")
    void exposesVendorTemplates() {
      var dashscope = service.catalog().stream()
          .filter(v -> "DASHSCOPE".equals(v.code()))
          .findFirst()
          .orElseThrow();

      assertThat(dashscope.requiresApiKey()).isTrue();
      assertThat(dashscope.supportedKinds()).contains(ProviderKind.ASR, ProviderKind.TTS);
      assertThat(dashscope.defaultModels().get(ProviderKind.CHAT)).isEqualTo("qwen3.5-flash");
    }
  }

  private LlmProviderRegistry.ResolvedConfig resolved(LlmProviderEntity row) {
    return new LlmProviderRegistry.ResolvedConfig(row.getId(), row.getProvider(), row.getName(),
        row.getBaseUrl(), "sk-1", codec.parse(row.getKind(), row.getConfig()), row.getUpdatedAt());
  }

  private SaveProviderConfigRequest chatSaveRequest() {
    return new SaveProviderConfigRequest(ProviderKind.CHAT, ProviderCode.DASHSCOPE, "百炼",
        "https://dashscope.aliyuncs.com/compatible-mode/v1", "sk-1", chatConfigJson());
  }

  private void stubSaveHappyPath() {
    when(providerRepository.existsByKindAndName(any(), any())).thenReturn(false);
    when(encryptionService.encrypt("sk-1")).thenReturn(encrypted());
  }

  private LlmActiveBindingEntity pointer(ProviderKind kind, Long bindingId) {
    LlmActiveBindingEntity entity = new LlmActiveBindingEntity();
    entity.setKind(kind);
    entity.setBindingId(bindingId);
    return entity;
  }

  private LlmProviderEntity row(Long id, ProviderKind kind) {
    LlmProviderEntity entity = new LlmProviderEntity();
    entity.setId(id);
    entity.setKind(kind);
    entity.setProvider(ProviderCode.DASHSCOPE);
    entity.setName("接入点" + id);
    entity.setBaseUrl("https://dashscope.aliyuncs.com/compatible-mode/v1");
    entity.setApiKeyCiphertext("cipher");
    entity.setApiKeyNonce("nonce");
    entity.setConfig(switch (kind) {
      case CHAT -> "{\"model\":\"qwen4-max\",\"temperature\":0.2}";
      case EMBEDDING -> "{\"model\":\"text-embedding-v3\",\"dimensions\":1024}";
      case ASR -> "{\"url\":\"wss://realtime\",\"model\":\"qwen3-asr-flash-realtime\","
          + "\"language\":\"zh\",\"format\":\"pcm\",\"sampleRate\":16000,"
          + "\"enableTurnDetection\":true,\"turnDetectionType\":\"server_vad\","
          + "\"turnDetectionThreshold\":0.0,\"turnDetectionSilenceDurationMs\":2000}";
      case TTS -> "{\"model\":\"qwen3-tts-flash-realtime\",\"voice\":\"Cherry\","
          + "\"format\":\"pcm\",\"sampleRate\":24000,\"mode\":\"server_commit\","
          + "\"languageType\":\"zh\",\"speechRate\":1.0,\"volume\":60}";
    });
    entity.setUpdatedAt(LocalDateTime.now());
    return entity;
  }
}
