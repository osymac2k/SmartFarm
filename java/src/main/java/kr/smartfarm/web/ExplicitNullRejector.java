package kr.smartfarm.web;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.BeanProperty;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JavaType;
import com.fasterxml.jackson.databind.JsonDeserializer;
import com.fasterxml.jackson.databind.JsonMappingException;
import com.fasterxml.jackson.databind.deser.ContextualDeserializer;
import com.fasterxml.jackson.databind.exc.InvalidNullException;
import java.io.IOException;

/**
 * 생략할 수 있지만 null 은 받지 않는 항목.
 *
 * <p>둘을 구분하지 않으면 {@code "enabled": null} 로 보낸 규칙이 기본값인 '사용'으로 저장돼 장비를 움직인다.
 * {@code @JsonSetter(nulls = FAIL)} 은 레코드에서 생략한 항목까지 거부해 쓸 수 없다.
 */
class ExplicitNullRejector extends JsonDeserializer<Object> implements ContextualDeserializer {

    private JavaType type;

    @Override
    public JsonDeserializer<?> createContextual(DeserializationContext context, BeanProperty property) {
        ExplicitNullRejector rejector = new ExplicitNullRejector();
        rejector.type = property.getType();
        return rejector;
    }

    @Override
    public Object deserialize(JsonParser parser, DeserializationContext context) throws IOException {
        return context.readValue(parser, type);
    }

    @Override
    public Object getNullValue(DeserializationContext context) throws JsonMappingException {
        throw InvalidNullException.from(context, null, type);
    }

    @Override
    public Object getAbsentValue(DeserializationContext context) {
        return null;
    }
}
