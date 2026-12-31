package io.github.llbb32236ctrl.clashnova;

/** 用户可读的业务错误，消息会原样显示在界面的提示或横幅里。 */
public class NovaError extends RuntimeException {
    public NovaError(String message) {
        super(message);
    }
}
