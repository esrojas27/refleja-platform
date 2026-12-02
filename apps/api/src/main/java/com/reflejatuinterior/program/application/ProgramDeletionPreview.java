package com.reflejatuinterior.program.application;

import java.util.Map;

public record ProgramDeletionPreview(ProgramData program, Map<String,Long> counts, String previewToken) {}
