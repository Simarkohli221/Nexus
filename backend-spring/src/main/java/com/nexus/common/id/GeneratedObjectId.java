package com.nexus.common.id;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.hibernate.annotations.IdGeneratorType;

/**
 * Marks a JPA {@code @Id} whose value is a new 24-character ObjectId-compatible string
 * when the entity is first persisted. An id that is already set (for example a migrated
 * MongoDB id) is kept.
 */
@IdGeneratorType(ObjectIdHibernateGenerator.class)
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.FIELD, ElementType.METHOD})
public @interface GeneratedObjectId {
}
