package io.github.om781.ordersaga.platform.messaging;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/** Event payloads to and from JSON, with the application's own Jackson mapper. */
public class EventJson {

    private final JsonMapper mapper;

    public EventJson(JsonMapper mapper) {
        this.mapper = mapper;
    }

    public String write(Object payload) {
        return mapper.writeValueAsString(payload);
    }

    /**
     * @throws UnprocessableMessageException if the payload is missing, isn't valid JSON, or doesn't fit the type
     *         (including a record constructor rejecting it)
     */
    public <T> T read(IncomingEvent event, Class<T> type) {
        try {
            T value = event.payload() == null ? null : mapper.readValue(event.payload(), type);
            if (value == null) {
                throw new UnprocessableMessageException(event.type() + " " + event.messageId() + " has no payload");
            }
            return value;
        } catch (JacksonException e) {
            throw new UnprocessableMessageException("Can't read " + event.type() + " " + event.messageId() + ": " + e.getOriginalMessage(), e);
        }
    }
}
