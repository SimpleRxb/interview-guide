package interview.guide.modules.llmprovider.service;

import interview.guide.common.ai.LlmProviderRegistry;
import interview.guide.common.exception.BusinessException;
import interview.guide.common.exception.ErrorCode;
import interview.guide.modules.llmprovider.model.ProviderKind;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 业务入口的前置检查：所需模型类型未配置时直接抛 7006，
 * 避免任务入了队列才在消费者里失败。
 *
 * <p>判据与设置页 {@code /status} 共用 {@link LlmProviderRegistry#findActive}，
 * 因此不会出现"横幅说已配置、调用时报 7006"，也不会反向多拦一次。
 */
@Component
@RequiredArgsConstructor
public class AiAvailabilityGuard {

  private final LlmProviderRegistry registry;

  /**
   * 按传入顺序探测，命中第一个未配置的类型就抛出带该类型名称的提示，
   * 后续类型不再读激活指针。
   *
   * @param kinds 该入口必需的模型类型
   * @throws BusinessException AI_NOT_CONFIGURED（7006）
   */
  public void require(ProviderKind... kinds) {
    for (ProviderKind kind : kinds) {
      Optional<LlmProviderRegistry.ResolvedConfig> active = registry.findActive(kind);
      if (active.isEmpty()) {
        throw new BusinessException(ErrorCode.AI_NOT_CONFIGURED,
            "尚未配置" + kind.label() + "服务，请先在设置页完成配置");
      }
    }
  }
}
