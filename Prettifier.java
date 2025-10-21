import java.io.*;
import java.nio.file.*;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.*;
import java.util.regex.*;

public class Prettifier {

    // Airport info maps
    private static Map<String, String> iataToAirport = new HashMap<>();
    private static Map<String, String> icaoToAirport = new HashMap<>();
    private static Map<String, String> iataToCity = new HashMap<>();
    private static Map<String, String> icaoToCity = new HashMap<>();

    public static void main(String[] args) {
        if (args.length == 1 && args[0].equals("-h")) {
            printUsage();
            return;
        }

        if (args.length != 3) {
            printUsage();
            return;
        }

        //usage
        String inputPath = args[0];
        String outputPath = args[1];
        String airportCsvPath = args[2];

        // Check files existence
        if (!Files.exists(Paths.get(inputPath))) {
            System.out.println("Input not found");
            return;
        }
        if (!Files.exists(Paths.get(airportCsvPath))) {
            System.out.println("Airport lookup not found");
            return;
        }

        try {
            loadAirportLookup(airportCsvPath);
        } catch (Exception e) {
            System.out.println("Airport lookup malformed");
            return;
        }

        try {
            List<String> lines = Files.readAllLines(Paths.get(inputPath));
            StringBuilder output = new StringBuilder();

            for (String line : lines) {
                // Clean vertical whitespace
                line = line.replaceAll("[\\v\\f\\r]", "\n");

                // Replace airport codes
                line = replaceAirportCodes(line);

                // Replace dates and times
                line = replaceDatesAndTimes(line);

                output.append(line).append("\n");
            }

            // Collapse multiple blank lines
            String finalOutput = output.toString().replaceAll("(?m)^[ \t]*\n{2,}", "\n\n");

            Files.write(Paths.get(outputPath), finalOutput.getBytes());

        } catch (IOException e) {
            System.out.println("Error processing files");
        }
    }

    private static void printUsage() {
        System.out.println("itinerary usage:");
        System.out.println("$ java Prettifier.java ./input.txt ./output.txt ./airport-lookup.csv");
    }

    private static void loadAirportLookup(String csvPath) throws Exception {
        List<String> lines = Files.readAllLines(Paths.get(csvPath));
        if (lines.isEmpty()) throw new Exception("Empty CSV");

        String[] headers = lines.get(0).split(",");
        Map<String, Integer> colIndex = new HashMap<>();
        for (int i = 0; i < headers.length; i++) colIndex.put(headers[i].trim(), i);

        String[] requiredCols = {"name","iso_country","municipality","icao_code","iata_code","coordinates"};
        for (String col : requiredCols) {
            if (!colIndex.containsKey(col)) throw new Exception("Missing column: " + col);
        }

        for (int i = 1; i < lines.size(); i++) {
            String[] cols = lines.get(i).split(",", -1);
            // Check for blank cells
            if (cols.length != headers.length) throw new Exception("Malformed row");
            for (String col : cols) if (col.trim().isEmpty()) throw new Exception("Empty cell");

            String name = cols[colIndex.get("name")].trim();
            String city = cols[colIndex.get("municipality")].trim();
            String iata = cols[colIndex.get("iata_code")].trim();
            String icao = cols[colIndex.get("icao_code")].trim();

            if (!iata.isEmpty()) {
                iataToAirport.put(iata, name);
                iataToCity.put(iata, city);
            }
            if (!icao.isEmpty()) {
                icaoToAirport.put(icao, name);
                icaoToCity.put(icao, city);
            }
        }
    }

    private static String replaceAirportCodes(String line) {
        // City name first (*# or *##)
        line = replacePattern(line, "\\*#([A-Z]{3})", iataToCity);
        line = replacePattern(line, "\\*##([A-Z]{4})", icaoToCity);
        // Airport names
        line = replacePattern(line, "#([A-Z]{3})", iataToAirport);
        line = replacePattern(line, "##([A-Z]{4})", icaoToAirport);

        return line;
    }

    private static String replacePattern(String text, String regex, Map<String, String> map) {
        Pattern pattern = Pattern.compile(regex);
        Matcher matcher = pattern.matcher(text);
        StringBuffer sb = new StringBuffer();
        while (matcher.find()) {
            String code = matcher.group(1);
            String replacement = map.getOrDefault(code, matcher.group(0));
            matcher.appendReplacement(sb, Matcher.quoteReplacement(replacement));
        }
        matcher.appendTail(sb);
        return sb.toString();
    }

    private static String replaceDatesAndTimes(String line) {
        // Dates D(....)
        line = replaceDatePattern(line, "D\\(([^)]+)\\)");
        // T12(...)
        line = replaceTimePattern(line, "T12\\(([^)]+)\\)", true);
        // T24(...)
        line = replaceTimePattern(line, "T24\\(([^)]+)\\)", false);

        return line;
    }

    private static String replaceDatePattern(String text, String regex) {
        Pattern pattern = Pattern.compile(regex);
        Matcher matcher = pattern.matcher(text);
        StringBuffer sb = new StringBuffer();
        DateTimeFormatter inputFormat = DateTimeFormatter.ISO_OFFSET_DATE_TIME;
        DateTimeFormatter outputFormat = DateTimeFormatter.ofPattern("dd MMM yyyy", Locale.ENGLISH);

        while (matcher.find()) {
            String original = matcher.group(1);
            try {
                OffsetDateTime odt = OffsetDateTime.parse(original, inputFormat);
                matcher.appendReplacement(sb, odt.format(outputFormat));
            } catch (DateTimeParseException e) {
                matcher.appendReplacement(sb, matcher.group(0));
            }
        }
        matcher.appendTail(sb);
        return sb.toString();
    }

    private static String replaceTimePattern(String text, String regex, boolean is12Hour) {
        Pattern pattern = Pattern.compile(regex);
        Matcher matcher = pattern.matcher(text);
        StringBuffer sb = new StringBuffer();

        while (matcher.find()) {
            String original = matcher.group(1);
            try {
                OffsetDateTime odt = OffsetDateTime.parse(original);
                String replacement;
                if (is12Hour) {
                    replacement = odt.format(DateTimeFormatter.ofPattern("hh:mma")) + " (" + formatOffset(odt.getOffset()) + ")";
                } else {
                    replacement = odt.format(DateTimeFormatter.ofPattern("HH:mm")) + " (" + formatOffset(odt.getOffset()) + ")";
                }
                matcher.appendReplacement(sb, replacement);
            } catch (DateTimeParseException e) {
                matcher.appendReplacement(sb, matcher.group(0));
            }
        }
        matcher.appendTail(sb);
        return sb.toString();
    }

    private static String formatOffset(ZoneOffset offset) {
        if (offset.equals(ZoneOffset.UTC)) return "(+00:00)";
        int seconds = offset.getTotalSeconds();
        int hours = Math.abs(seconds / 3600);
        int minutes = Math.abs((seconds % 3600) / 60);
        String sign = seconds >= 0 ? "+" : "-";
        return String.format("%s%02d:%02d", sign, hours, minutes);
    }
}