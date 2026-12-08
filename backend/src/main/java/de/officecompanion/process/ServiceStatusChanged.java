package de.officecompanion.process;

import java.util.List;

/** Spring-Event: Der Zustand mindestens eines Dienstes hat sich geändert. */
public record ServiceStatusChanged(List<ServiceStatus> services) {
}
