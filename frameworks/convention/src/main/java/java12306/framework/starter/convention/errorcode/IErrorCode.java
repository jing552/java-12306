package java12306.framework.starter.convention.errorcode;


/**
 * 错误码接口
 */

public interface IErrorCode {

    /**
     * 获取错误码
     */
    String code();

    /**
     * 获取错误消息
     */
    String message();
}
