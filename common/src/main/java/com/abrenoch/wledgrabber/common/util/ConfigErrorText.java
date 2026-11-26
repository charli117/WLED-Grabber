package com.abrenoch.wledgrabber.common.util;

import android.content.Context;

import com.abrenoch.wledgrabber.common.R;

/**
 * Single mapping from structured field errors to localized "label: message"
 * text. UI adapters render validation failures here instead of exposing raw
 * field keys, enum names or validator detail strings.
 */
public final class ConfigErrorText {
    private ConfigErrorText() {
    }

    /** @return the localized "label: message", or "" when the error is null. */
    public static String describe(Context context, FieldError error) {
        if (error == null) {
            return "";
        }
        return ConfigFieldLabels.label(context, error.field()) + ": " + message(context, error.code());
    }

    private static String message(Context context, FieldError.Code code) {
        switch (code) {
            case EMPTY: return context.getString(R.string.config_error_empty);
            case NOT_A_NUMBER: return context.getString(R.string.config_error_number);
            case OUT_OF_RANGE: return context.getString(R.string.config_error_range);
            case CROSS_FIELD: return context.getString(R.string.config_error_cross);
            case UNSUPPORTED_SCHEMA: return context.getString(R.string.config_error_schema);
            case CONFIG_MISSING: return context.getString(R.string.config_error_missing);
            case STORAGE: return context.getString(R.string.config_error_storage);
            case CAPABILITY_MISSING: return context.getString(R.string.config_error_capability);
            case STALE_OBSERVATION: return context.getString(R.string.config_error_stale);
            case IDENTITY_CHANGED: return context.getString(R.string.config_error_identity);
            case COUNT_MISMATCH: return context.getString(R.string.config_error_count);
            case UNSUPPORTED_HARDWARE: return context.getString(R.string.config_error_hardware);
            case CONFIRMATION_REQUIRED: return context.getString(R.string.config_error_confirmation);
            default: return context.getString(R.string.config_error_invalid);
        }
    }
}