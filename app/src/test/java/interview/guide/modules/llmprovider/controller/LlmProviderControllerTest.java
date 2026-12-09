package interview.guide.modules.llmprovider.controller;

import interview.guide.common.result.Result;
import interview.guide.modules.llmprovider.dto.ActivateRequest;
import interview.guide.modules.llmprovider.dto.AiStatusResponse;
import interview.guide.modules.llmprovider.dto.KindStatus;
import interview.guide.modules.llmprovider.dto.ProviderConfigDTO;
import interview.guide.modules.llmprovider.dto.ProviderTestResult;
import interview.guide.modules.llmprovider.dto.SaveProviderConfigRequest;
import interview.guide.modules.llmprovider.dto.UpdateProviderConfigRequest;
import interview.guide.modules.llmprovider.model.ChatConfig;
import interview.guide.modules.llmprovider.model.ProviderCode;
import interview.guide.modules.llmprovider.model.ProviderKind;
import interview.guide.modules.llmprovider.service.LlmProviderConfigService;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("LlmProviderController 测试")
class LlmProviderControllerTest {

  @Mock private LlmProviderConfigService configService;
  @InjectMocks private LlmProviderController controller;

  private ProviderConfigDTO dto(Long id, ProviderKind kind) {
    return ProviderConfigDTO.builder()
        .id(id)
        .kind(kind)
        .provider(ProviderCode.DASHSCOPE)
        .name(kind.label() + "接入点")
        .baseUrl("https://dashscope.aliyuncs.com/compatible-mode/v1")
        .maskedApiKey("sk-***890")
        .active(false)
        .config(new ChatConfig("qwen4-max", 0.2))
        .build();
  }

  @Test
  @DisplayName("list 不带 kind 时返回全部接入点")
  void listWithoutKindReturnsAll() {
    when(configService.listConfigs()).thenReturn(List.of(
        dto(1L, ProviderKind.CHAT), dto(2L, ProviderKind.ASR)));

    Result<List<ProviderConfigDTO>> result = controller.list(null);

    assertThat(result.getCode()).isEqualTo(200);
    assertThat(result.getData()).hasSize(2);
  }

  @Test
  @DisplayName("list 带 kind 时只返回该类型的接入点")
  void listFiltersByKind() {
    when(configService.listConfigs()).thenReturn(List.of(
        dto(1L, ProviderKind.CHAT), dto(2L, ProviderKind.ASR)));

    Result<List<ProviderConfigDTO>> result = controller.list(ProviderKind.ASR);

    assertThat(result.getData()).singleElement()
        .satisfies(config -> assertThat(config.kind()).isEqualTo(ProviderKind.ASR));
  }

  @Test
  @DisplayName("create 返回新建接入点的 id")
  void createReturnsGeneratedId() {
    SaveProviderConfigRequest request = new SaveProviderConfigRequest(ProviderKind.CHAT,
        ProviderCode.DASHSCOPE, "百炼", "https://dashscope.aliyuncs.com/compatible-mode/v1",
        "sk-1234567890", Map.of("model", "qwen4-max"));
    when(configService.saveConfig(request)).thenReturn(7L);

    Result<Long> result = controller.create(request);

    assertThat(result.getData()).isEqualTo(7L);
    verify(configService).saveConfig(request);
  }

  @Test
  @DisplayName("update 委托 service 并返回空数据")
  void updateDelegatesToService() {
    UpdateProviderConfigRequest request = new UpdateProviderConfigRequest(
        "新名字", null, null, null);

    Result<Void> result = controller.update(9L, request);

    assertThat(result.getCode()).isEqualTo(200);
    verify(configService).updateConfig(9L, request);
  }

  @Test
  @DisplayName("delete 委托 service")
  void deleteDelegatesToService() {
    doNothing().when(configService).deleteConfig(9L);

    Result<Void> result = controller.delete(9L);

    assertThat(result.getCode()).isEqualTo(200);
    verify(configService).deleteConfig(9L);
  }

  @Test
  @DisplayName("activate 委托 service")
  void activateDelegatesToService() {
    ActivateRequest request = new ActivateRequest(ProviderKind.CHAT, 9L);

    Result<Void> result = controller.activate(request);

    assertThat(result.getCode()).isEqualTo(200);
    verify(configService).activate(request);
  }

  @Test
  @DisplayName("test 返回按类型分派的连通性结果")
  void testReturnsConnectivityResult() {
    when(configService.testConfig(9L)).thenReturn(
        ProviderTestResult.builder().success(true).message("连接成功").model("qwen4-max").build());

    Result<ProviderTestResult> result = controller.test(9L);

    assertThat(result.getData().success()).isTrue();
    verify(configService).testConfig(9L);
  }

  @Test
  @DisplayName("status 返回四类模型的配置状态")
  void statusReturnsFourKinds() {
    when(configService.status()).thenReturn(new AiStatusResponse(
        new KindStatus(true, "DASHSCOPE", "百炼对话", "qwen4-max"),
        KindStatus.notConfigured(), KindStatus.notConfigured(), KindStatus.notConfigured()));

    Result<AiStatusResponse> result = controller.status();

    assertThat(result.getData().chat().configured()).isTrue();
    assertThat(result.getData().tts().configured()).isFalse();
  }

  @Test
  @DisplayName("catalog 返回厂商模板")
  void catalogReturnsVendorTemplates() {
    when(configService.catalog()).thenReturn(List.of());

    Result<?> result = controller.catalog();

    assertThat(result.getCode()).isEqualTo(200);
    verify(configService).catalog();
  }
}
