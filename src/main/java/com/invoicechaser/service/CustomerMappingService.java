package com.invoicechaser.service;

import com.invoicechaser.model.CustomerEmailMapping;
import com.invoicechaser.repository.CustomerEmailMappingRepository;
import org.apache.poi.ss.usermodel.*;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.time.LocalDateTime;
import java.util.*;

@Service
public class CustomerMappingService {

    private final CustomerEmailMappingRepository repository;

    public CustomerMappingService(CustomerEmailMappingRepository repository) {
        this.repository = repository;
    }

    public int importMappings(MultipartFile file) throws IOException {
        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("Mapping file is empty.");
        }
        String name = Optional.ofNullable(file.getOriginalFilename()).orElse("mapping");
        String lower = name.toLowerCase(Locale.ROOT);
        List<MappingRow> rows;
        if (lower.endsWith(".csv")) {
            rows = parseCsv(file);
        } else if (lower.endsWith(".xlsx")) {
            rows = parseXlsx(file);
        } else {
            throw new IllegalArgumentException("Only .csv or .xlsx mapping files are supported.");
        }

        int upserted = 0;
        for (MappingRow row : rows) {
            String email = normalizeEmail(row.email());
            String customerName = normalizeName(row.customerName());
            if (email == null || customerName == null) {
                continue;
            }
            CustomerEmailMapping mapping = repository.findByEmailIgnoreCase(email).orElseGet(CustomerEmailMapping::new);
            ensureCustomerUid(mapping);
            mapping.setEmail(email);
            mapping.setCustomerName(customerName);
            mapping.setSourceFileName(name);
            mapping.setUpdatedAt(LocalDateTime.now());
            repository.save(mapping);
            upserted++;
        }
        return upserted;
    }

    public Optional<CustomerEmailMapping> resolveCustomerByUid(String customerUid) {
        if (customerUid == null || customerUid.isBlank()) {
            return Optional.empty();
        }
        return repository.findByCustomerUid(customerUid.trim());
    }

    public Optional<CustomerEmailMapping> resolveCustomerByEmail(String email) {
        String normalized = normalizeEmail(email);
        if (normalized == null) {
            return Optional.empty();
        }
        return repository.findByEmailIgnoreCase(normalized);
    }

    public Optional<CustomerEmailMapping> resolveUniqueCustomerByName(String customerName) {
        String normalized = normalizeName(customerName);
        if (normalized == null) {
            return Optional.empty();
        }
        List<CustomerEmailMapping> matches = repository.findByCustomerNameIgnoreCase(normalized);
        return matches.size() == 1 ? Optional.of(matches.get(0)) : Optional.empty();
    }

    public Optional<String> resolveEmailByCustomerName(String customerName) {
        return resolveUniqueCustomerByName(customerName).map(CustomerEmailMapping::getEmail);
    }

    public Page<CustomerEmailMapping> listMappings(int page, int size, String sortBy, String sortDir) {
        int safePage = Math.max(page, 0);
        int safeSize = Math.min(Math.max(size, 1), 200);
        String field = (sortBy == null || sortBy.isBlank()) ? "updatedAt" : sortBy;
        Sort.Direction direction = "asc".equalsIgnoreCase(sortDir) ? Sort.Direction.ASC : Sort.Direction.DESC;
        Pageable pageable = PageRequest.of(safePage, safeSize, Sort.by(direction, field));
        return repository.findAll(pageable);
    }

    public CustomerEmailMapping upsertMapping(Long id, String customerName, String email) {
        String normalizedEmail = normalizeEmail(email);
        if (normalizedEmail == null) {
            throw new IllegalArgumentException("email is required and must be valid.");
        }
        String normalizedName = normalizeName(customerName);
        if (normalizedName == null) {
            throw new IllegalArgumentException("customerName is required.");
        }
        if (id != null && repository.existsByEmailIgnoreCaseAndIdNot(normalizedEmail, id)) {
            throw new IllegalArgumentException("Another customer already uses this email.");
        }
        if (id == null && repository.findByEmailIgnoreCase(normalizedEmail).isPresent()) {
            throw new IllegalArgumentException("Customer mapping already exists for this email.");
        }

        CustomerEmailMapping mapping = (id == null)
                ? new CustomerEmailMapping()
                : repository.findById(id).orElseThrow(() -> new NoSuchElementException("Customer mapping not found."));

        ensureCustomerUid(mapping);
        mapping.setCustomerName(normalizedName);
        mapping.setEmail(normalizedEmail);
        mapping.setSourceFileName(id == null ? "manual" : mapping.getSourceFileName());
        mapping.setUpdatedAt(LocalDateTime.now());
        return repository.save(mapping);
    }

    public void deleteMapping(Long id) {
        if (!repository.existsById(id)) {
            throw new NoSuchElementException("Customer mapping not found.");
        }
        repository.deleteById(id);
    }

    private void ensureCustomerUid(CustomerEmailMapping mapping) {
        if (mapping.getCustomerUid() == null || mapping.getCustomerUid().isBlank()) {
            mapping.setCustomerUid("cus_" + UUID.randomUUID().toString().replace("-", ""));
        }
    }

    private List<MappingRow> parseCsv(MultipartFile file) throws IOException {
        List<MappingRow> result = new ArrayList<>();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(file.getInputStream()))) {
            String header = reader.readLine();
            if (header == null) {
                return result;
            }
            String[] columns = splitCsv(header);
            int emailIndex = findColumn(columns, "primary_email", "email", "customeremail");
            int nameIndex = findColumn(columns, "customer_name", "name");
            if (emailIndex < 0) {
                throw new IllegalArgumentException("Mapping file must contain a primary_email or email column.");
            }
            if (nameIndex < 0) {
                throw new IllegalArgumentException("Mapping file must contain a customer_name or name column.");
            }
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.isBlank()) {
                    continue;
                }
                String[] row = splitCsv(line);
                if (emailIndex < row.length) {
                    String customerName = nameIndex >= 0 && nameIndex < row.length ? row[nameIndex] : null;
                    result.add(new MappingRow(row[emailIndex], customerName));
                }
            }
        }
        return result;
    }

    private List<MappingRow> parseXlsx(MultipartFile file) throws IOException {
        List<MappingRow> result = new ArrayList<>();
        try (Workbook workbook = WorkbookFactory.create(file.getInputStream())) {
            Sheet sheet = workbook.getSheetAt(0);
            if (sheet == null || sheet.getPhysicalNumberOfRows() == 0) {
                return result;
            }
            Row header = sheet.getRow(0);
            int emailIndex = findColumn(header, "primary_email", "email", "customeremail");
            int nameIndex = findColumn(header, "customer_name", "name");
            if (emailIndex < 0) {
                throw new IllegalArgumentException("Mapping file must contain a primary_email or email column.");
            }
            if (nameIndex < 0) {
                throw new IllegalArgumentException("Mapping file must contain a customer_name or name column.");
            }
            DataFormatter formatter = new DataFormatter();
            for (int i = 1; i <= sheet.getLastRowNum(); i++) {
                Row row = sheet.getRow(i);
                if (row == null) {
                    continue;
                }
                String email = formatter.formatCellValue(row.getCell(emailIndex));
                String name = nameIndex >= 0 ? formatter.formatCellValue(row.getCell(nameIndex)) : null;
                result.add(new MappingRow(email, name));
            }
        }
        return result;
    }

    private int findColumn(String[] columns, String... aliases) {
        Set<String> names = new HashSet<>();
        for (String alias : aliases) {
            names.add(alias.toLowerCase(Locale.ROOT));
        }
        for (int i = 0; i < columns.length; i++) {
            if (names.contains(columns[i].trim().toLowerCase(Locale.ROOT))) {
                return i;
            }
        }
        return -1;
    }

    private int findColumn(Row headerRow, String... aliases) {
        DataFormatter formatter = new DataFormatter();
        List<String> columns = new ArrayList<>();
        for (int i = 0; i < headerRow.getLastCellNum(); i++) {
            columns.add(formatter.formatCellValue(headerRow.getCell(i)));
        }
        return findColumn(columns.toArray(new String[0]), aliases);
    }

    private String[] splitCsv(String line) {
        return line.split(",", -1);
    }

    private String normalizeEmail(String email) {
        if (email == null) {
            return null;
        }
        String normalized = email.trim().toLowerCase(Locale.ROOT);
        if (normalized.isEmpty()) {
            return null;
        }
        if (!normalized.matches("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$")) {
            return null;
        }
        return normalized;
    }

    private String normalizeName(String name) {
        if (name == null) {
            return null;
        }
        String normalized = name.trim();
        return normalized.isEmpty() ? null : normalized;
    }

    private record MappingRow(String email, String customerName) {
    }
}
