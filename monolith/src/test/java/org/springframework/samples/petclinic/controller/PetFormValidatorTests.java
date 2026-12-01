package org.springframework.samples.petclinic.controller;

import org.junit.jupiter.api.Test;
import org.springframework.validation.BeanPropertyBindingResult;
import org.springframework.validation.Errors;

import static org.assertj.core.api.Assertions.assertThat;

class PetFormValidatorTests {

    private final PetFormValidator validator = new PetFormValidator();

    @Test
    void blankNameAndMissingBirthDateAreReported() {
        PetForm form = new PetForm();
        form.setId(1); // existing pet: type not required
        form.setName("");
        form.setBirthDate(null);

        Errors errors = new BeanPropertyBindingResult(form, "petForm");
        validator.validate(form, errors);

        assertThat(errors.getFieldError("name")).isNotNull();
        assertThat(errors.getFieldError("name").getCode()).isEqualTo("required");
        assertThat(errors.getFieldError("birthDate")).isNotNull();
        assertThat(errors.getFieldError("birthDate").getCode()).isEqualTo("required");
        assertThat(errors.getFieldError("type")).isNull();
    }

    @Test
    void validFormHasNoErrors() {
        PetForm form = new PetForm();
        form.setName("Betty");
        form.setType("hamster");
        form.setBirthDate(java.time.LocalDate.of(2015, 2, 12));

        Errors errors = new BeanPropertyBindingResult(form, "petForm");
        validator.validate(form, errors);

        assertThat(errors.hasErrors()).isFalse();
    }
}
