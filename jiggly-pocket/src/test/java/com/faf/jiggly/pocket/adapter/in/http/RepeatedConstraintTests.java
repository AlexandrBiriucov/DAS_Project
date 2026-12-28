package com.faf.jiggly.pocket.adapter.in.http;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

import java.lang.annotation.Annotation;
import java.lang.reflect.AnnotatedElement;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The same constraint twice on one field or parameter (e.g. two {@code @Pattern}) works with javac, but the compiler of
 * VS Code writes a broken class file for it: every request then ends in a 500 ("Duplicate annotation"). VS Code compiles
 * into the same folder as Maven, so such a class can get into the jar. Use one constraint with one rule instead.
 */
class RepeatedConstraintTests {

    @Test
    void noFieldOrParameterHasTheSameConstraintTwice() throws Exception {
        var checked = 0;
        var problems = new ArrayList<String>();
        for (var file : new PathMatchingResourcePatternResolver().getResources("classpath*:com/faf/jiggly/pocket/adapter/in/http/*.class")) {
            var type = Class.forName("com.faf.jiggly.pocket.adapter.in.http." + file.getFilename().replace(".class", ""));
            var elements = new ArrayList<AnnotatedElement>(List.of(type.getDeclaredFields()));
            for (var method : type.getDeclaredMethods()) {
                elements.addAll(List.of(method.getParameters()));
            }
            for (var element : elements) {
                checked++;
                for (var annotation : element.getDeclaredAnnotations()) {
                    if (isRepeated(annotation)) {
                        problems.add(type.getSimpleName() + ": " + element);
                    }
                }
            }
        }
        assertThat(checked).isGreaterThan(50);   // otherwise the search itself is broken
        assertThat(problems).isEmpty();
    }

    /** Several equal constraints are packed into the container {@code Pattern.List}, {@code Size.List}, ... */
    private static boolean isRepeated(Annotation annotation) {
        var type = annotation.annotationType();
        return type.getName().startsWith("jakarta.validation.") && type.getSimpleName().equals("List");
    }
}
