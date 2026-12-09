package interview.guide.modules.llmprovider.controller;

import interview.guide.common.annotation.RateLimit;
import interview.guide.common.result.Result;
import interview.guide.modules.llmprovider.dto.ActivateRequest;
import interview.guide.modules.llmprovider.dto.AiStatusResponse;
import interview.guide.modules.llmprovider.dto.ProviderConfigDTO;
import interview.guide.modules.llmprovider.dto.ProviderTestResult;
import interview.guide.modules.llmprovider.dto.SaveProviderConfigRequest;
import interview.guide.modules.llmprovider.dto.UpdateProviderConfigRequest;
import interview.guide.modules.llmprovider.dto.VendorTemplateDTO;
import interview.guide.modules.llmprovider.model.ProviderKind;
import interview.guide.modules.llmprovider.service.LlmProviderConfigService;
import jakarta.validation.Valid;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/llm-provider")
@RequiredArgsConstructor
public class LlmProviderController {

  private final LlmProviderConfigService configService;

  @GetMapping("/configs")
  @RateLimit(dimension = RateLimit.Dimension.GLOBAL, count = 30)
  public Result<List<ProviderConfigDTO>> list(@RequestParam(required = false) ProviderKind kind) {
    List<ProviderConfigDTO> configs = configService.listConfigs();
    return Result.success(kind == null
        ? configs
        : configs.stream().filter(config -> config.kind() == kind).toList());
  }

  @GetMapping("/configs/{id}")
  @RateLimit(dimension = RateLimit.Dimension.GLOBAL, count = 30)
  public Result<ProviderConfigDTO> get(@PathVariable Long id) {
    return Result.success(configService.getConfig(id));
  }

  @PostMapping("/configs")
  @RateLimit(dimension = RateLimit.Dimension.GLOBAL, count = 5)
  public Result<Long> create(@RequestBody @Valid SaveProviderConfigRequest request) {
    return Result.success(configService.saveConfig(request));
  }

  @PutMapping("/configs/{id}")
  @RateLimit(dimension = RateLimit.Dimension.GLOBAL, count = 5)
  public Result<Void> update(@PathVariable Long id,
      @RequestBody UpdateProviderConfigRequest request) {
    configService.updateConfig(id, request);
    return Result.success();
  }

  @DeleteMapping("/configs/{id}")
  @RateLimit(dimension = RateLimit.Dimension.GLOBAL, count = 5)
  public Result<Void> delete(@PathVariable Long id) {
    configService.deleteConfig(id);
    return Result.success();
  }

  @PutMapping("/active")
  @RateLimit(dimension = RateLimit.Dimension.GLOBAL, count = 10)
  public Result<Void> activate(@RequestBody @Valid ActivateRequest request) {
    configService.activate(request);
    return Result.success();
  }

  @PostMapping("/configs/{id}/test")
  @RateLimit(dimension = RateLimit.Dimension.GLOBAL, count = 10)
  public Result<ProviderTestResult> test(@PathVariable Long id) {
    return Result.success(configService.testConfig(id));
  }

  @GetMapping("/status")
  @RateLimit(dimension = RateLimit.Dimension.GLOBAL, count = 60)
  public Result<AiStatusResponse> status() {
    return Result.success(configService.status());
  }

  @GetMapping("/catalog")
  @RateLimit(dimension = RateLimit.Dimension.GLOBAL, count = 30)
  public Result<List<VendorTemplateDTO>> catalog() {
    return Result.success(configService.catalog());
  }
}
