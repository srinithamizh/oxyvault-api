package in.srinithamizh.oxyvault.service;

import java.util.UUID;

/** Null means a directory update may have affected multiple administrators. */
public record AccountChanged(UUID owner) {}
