package com.stocksync.stocksync.auth;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import jakarta.validation.Constraint;
import jakarta.validation.Payload;

/** Rejects addresses at known throwaway inbox providers, including their subdomains. */
@Target(ElementType.FIELD)
@Retention(RetentionPolicy.RUNTIME)
@Constraint(validatedBy = DisposableEmailValidator.class)
public @interface NotDisposableEmail {

    String message() default "use a permanent email address, not a disposable one";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};
}
