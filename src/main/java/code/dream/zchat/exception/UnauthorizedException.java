package code.dream.zchat.exception;

/**
 * 未登录异常
 */
public class UnauthorizedException extends RuntimeException {
    public UnauthorizedException() {
        super("未登录");
    }
}
