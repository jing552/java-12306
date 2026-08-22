package java12306.framework.starter.convention.exception;

import java12306.framework.starter.convention.errorcode.IErrorCode;
import com.google.common.base.Strings;
import lombok.Getter;

import java.util.Optional;

@Getter
public class AbstractException extends RuntimeException {

    public final String errorCode;

    public final String errorMessage;
    public AbstractException(String errorCode, String errorMessage) {
        this.errorCode = errorCode;
        this.errorMessage = errorMessage;
    }
    public AbstractException(String message, Throwable throwable, IErrorCode errorCode) {
        super(message, throwable);
        this.errorCode = errorCode.code();
        this.errorMessage = Optional.ofNullable(Strings.emptyToNull(message)).orElse(errorCode.message());
    }
}
