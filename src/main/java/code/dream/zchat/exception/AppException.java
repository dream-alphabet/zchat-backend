package code.dream.zchat.exception;

/**
 * 自定义业务异常
 */
public class AppException extends RuntimeException{
    public AppException(String message) {
        super(message);
    }
}
