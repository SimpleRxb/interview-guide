package interview.guide.common.exception;

import lombok.Getter;

/**
 * 业务异常
 */
@Getter
public class BusinessException extends RuntimeException {

    /** cause 链查找深度上限：驱动层/JPA 包装链可能很深，且自引用会造成死循环。 */
    private static final int MAX_CAUSE_DEPTH = 5;

    private final Integer code;
    private final String message;

    public BusinessException(ErrorCode errorCode) {
        this(errorCode, errorCode.getMessage(), null);
    }

    public BusinessException(ErrorCode errorCode, String message) {
        this(errorCode, message, null);
    }

    public BusinessException(Integer code, String message) {
        super(message);
        this.code = code;
        this.message = message;
    }

    public BusinessException(String message) {
        this(ErrorCode.INTERNAL_ERROR.getCode(), message);
    }

    public BusinessException(String message, Throwable cause) {
        super(message, cause);
        this.code = ErrorCode.INTERNAL_ERROR.getCode();
        this.message = message;
    }

    public BusinessException(ErrorCode errorCode, String message, Throwable cause) {
        super(message, cause);
        this.code = errorCode.getCode();
        this.message = message;
    }

    /**
     * 沿 cause 链查找指定业务码，最深 {@value #MAX_CAUSE_DEPTH} 层。
     * Service 层习惯用 BusinessException(外层码, 外层文案, cause) 重包根因，
     * 只看顶层会漏掉真正的失败原因。找不到返回 null。
     */
    public static BusinessException findInChain(Throwable error, ErrorCode code) {
        Throwable current = error;
        for (int depth = 0; current != null && depth < MAX_CAUSE_DEPTH; depth++) {
            if (current instanceof BusinessException business
                && code.getCode().equals(business.getCode())) {
                return business;
            }
            Throwable cause = current.getCause();
            // 自引用或回指起点的 cause 链会继续下去，有界判定优先保证不死循环
            if (cause == current || cause == error) {
                break;
            }
            current = cause;
        }
        return null;
    }
}
