package interview.guide.common.exception;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

@DisplayName("BusinessException.findInChain 沿 cause 链有界查找业务码")
class BusinessExceptionFindInChainTest {

  private static final String TARGET_MESSAGE = "尚未配置对话服务，请先在设置页完成配置";

  /** 构造目标码位于第 layer 层的链（最外层记为第 1 层），每层都是 BusinessException。 */
  private static BusinessException chainWithTargetAt(int layer) {
    BusinessException target = new BusinessException(ErrorCode.AI_NOT_CONFIGURED, TARGET_MESSAGE);
    Exception current = target;
    for (int i = layer - 1; i >= 1; i--) {
      current = new BusinessException(ErrorCode.RESUME_ANALYSIS_FAILED, "包装层 " + i, current);
    }
    return (BusinessException) current;
  }

  /** cause 可被改写的异常，用来搭出真实存在的环（普通异常的 cause 只能设一次）。 */
  private static final class CyclicException extends RuntimeException {

    private Throwable link;

    private CyclicException(String message) {
      super(message);
    }

    private void linkTo(Throwable other) {
      this.link = other;
    }

    @Override
    public synchronized Throwable getCause() {
      return link;
    }
  }

  @Nested
  @DisplayName("命中位置")
  class HitPositions {

    @Test
    @DisplayName("顶层就是 7006 时直接命中，返回该实例")
    void findsTopLevelMatch() {
      BusinessException top = new BusinessException(ErrorCode.AI_NOT_CONFIGURED, TARGET_MESSAGE);

      assertThat(BusinessException.findInChain(top, ErrorCode.AI_NOT_CONFIGURED)).isSameAs(top);
    }

    @Test
    @DisplayName("第 3 层命中时返回链上那个实例，而不是顶层")
    void findsThirdLevelMatchAndReturnsChainInstance() {
      BusinessException target = new BusinessException(ErrorCode.AI_NOT_CONFIGURED, TARGET_MESSAGE);
      BusinessException outer = new BusinessException(ErrorCode.RESUME_ANALYSIS_FAILED, "简历分析失败",
          new IllegalStateException("驱动层包装", target));

      assertThat(BusinessException.findInChain(outer, ErrorCode.AI_NOT_CONFIGURED))
          .isSameAs(target)
          .hasMessageContaining("设置页");
    }

    @Test
    @DisplayName("非 BusinessException 混在链里也能穿过去")
    void passesThroughNonBusinessException() {
      BusinessException target = new BusinessException(ErrorCode.AI_NOT_CONFIGURED, TARGET_MESSAGE);
      RuntimeException outer = new IllegalStateException("JPA 包装",
          new BusinessException(ErrorCode.RESUME_ANALYSIS_FAILED, "简历分析失败",
              new IllegalArgumentException("响应不是合法 JSON", target)));

      assertThat(BusinessException.findInChain(outer, ErrorCode.AI_NOT_CONFIGURED)).isSameAs(target);
    }

    @Test
    @DisplayName("链上没有目标码时返回 null，不得放宽为任意 BusinessException")
    void returnsNullWhenCodeAbsent() {
      BusinessException chain = new BusinessException(ErrorCode.AI_SERVICE_TIMEOUT, "超时",
          new BusinessException(ErrorCode.RESUME_ANALYSIS_FAILED, "简历分析失败"));

      assertThat(BusinessException.findInChain(chain, ErrorCode.AI_NOT_CONFIGURED)).isNull();
    }

    @Test
    @DisplayName("cause 为 null 的单点异常也能判定，命中与不命中各一条")
    void handlesNullCauseTail() {
      assertThat(BusinessException.findInChain(
          new BusinessException(ErrorCode.AI_NOT_CONFIGURED, TARGET_MESSAGE),
          ErrorCode.AI_NOT_CONFIGURED)).isNotNull();
      assertThat(BusinessException.findInChain(
          new BusinessException(ErrorCode.RESUME_ANALYSIS_FAILED, "简历分析失败"),
          ErrorCode.AI_NOT_CONFIGURED)).isNull();
    }
  }

  @Nested
  @DisplayName("深度边界与环")
  class DepthBoundAndCycles {

    @Test
    @DisplayName("第 5 层命中：上限内的最后一层必须认得出")
    void findsMatchAtDepthLimit() {
      assertThat(BusinessException.findInChain(chainWithTargetAt(5), ErrorCode.AI_NOT_CONFIGURED))
          .isNotNull()
          .hasFieldOrPropertyWithValue("code", ErrorCode.AI_NOT_CONFIGURED.getCode());
    }

    @Test
    @DisplayName("第 6 层不命中：判定必须有界，超出上限就放过")
    void missesMatchBeyondDepthLimit() {
      assertThat(BusinessException.findInChain(chainWithTargetAt(6), ErrorCode.AI_NOT_CONFIGURED))
          .isNull();
    }

    @Test
    @DisplayName("顶层 7006 且 cause 指向自身时不死循环，命中顶层")
    void selfReferencingCauseTerminatesOnHit() {
      BusinessException selfReferencing =
          new BusinessException(ErrorCode.AI_NOT_CONFIGURED, TARGET_MESSAGE) {
            @Override
            public synchronized Throwable getCause() {
              return this;
            }
          };

      assertThat(BusinessException.findInChain(selfReferencing, ErrorCode.AI_NOT_CONFIGURED))
          .isSameAs(selfReferencing);
    }

    @Test
    @DisplayName("cause 指向自身且不命中时不死循环，返回 null")
    void selfReferencingCauseWithoutMatchReturnsNull() {
      BusinessException selfReferencing = new BusinessException(ErrorCode.RESUME_ANALYSIS_FAILED,
          "cause 指向自身") {
        @Override
        public synchronized Throwable getCause() {
          return this;
        }
      };

      assertThat(BusinessException.findInChain(selfReferencing, ErrorCode.AI_NOT_CONFIGURED))
          .isNull();
    }

    @Test
    @DisplayName("两节点环 A→B→A 不死循环，返回 null")
    void twoNodeCycleTerminates() {
      CyclicException a = new CyclicException("A");
      CyclicException b = new CyclicException("B");
      a.linkTo(b);
      b.linkTo(a);

      assertThat(BusinessException.findInChain(a, ErrorCode.AI_NOT_CONFIGURED)).isNull();
    }

    @Test
    @DisplayName("三节点环 A→B→C→A 不死循环，返回 null")
    void threeNodeCycleTerminates() {
      CyclicException a = new CyclicException("A");
      CyclicException b = new CyclicException("B");
      CyclicException c = new CyclicException("C");
      a.linkTo(b);
      b.linkTo(c);
      c.linkTo(a);

      assertThat(BusinessException.findInChain(a, ErrorCode.AI_NOT_CONFIGURED)).isNull();
    }
  }
}
