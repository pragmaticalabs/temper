package org.pragmatica.temper.testsupport;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;


/// The per-test bound of `ReapChildrenExtension` for this test (or every test of this class): the children the test started
/// are killed once it has run `seconds`, whatever the test (or a shell loop inside its child) is doing. Without it the module's
/// `temper.test.childBoundSeconds` applies (`junit-platform.properties`), or 900 s.
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.METHOD, ElementType.TYPE})
public @interface ChildBound {
    long seconds();
}
