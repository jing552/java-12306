package java12306.framework.starter.bases;

import lombok.NoArgsConstructor;

import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

@NoArgsConstructor
public class singleton {

    /**
     * 单例对象缓存，使用ConcurrentHashMap保证线程安全
     */
    private static final ConcurrentHashMap<String, Object> conCurrent = new ConcurrentHashMap<>();

    /**
     * 根据key获取单例对象
     */
    public static <T> T get(String key) {
        return (T) conCurrent.get(key);
    }

    /**
     * 根据key获取单例对象，如果不存在则使用supplier创建
     */
    public static <T> T get(String key, Supplier<T> supplier){
        if (key == null || supplier == null) {
            return null;
        }
        return (T) conCurrent.computeIfAbsent(key, k -> supplier.get());
    }
    /**
     * put：以类全限定名为key存入对象，如果对象为空则不存入
     */
    public static void put(Object value) {
        if (value == null) {
            return;
        }
        put(value.getClass().getName(), value);
    }

    /**
     * put：自定义key存入对象，如果对象为空则不存入
     */
    public static void put(String key, Object value) {
        if (key == null || value == null) {
            return;
        }
        conCurrent.put(key, value);
    }


}
