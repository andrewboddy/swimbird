package com.swimbird.fx.dto;

import java.util.List;

public record BulkResponse(List<BulkResultEntry> results) {}
