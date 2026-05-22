package com.swimbird.fx.dto;

import java.util.List;

public record BulkRequest(List<String> instruments, List<String> dates) {}
