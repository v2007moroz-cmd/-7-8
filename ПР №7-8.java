public class Main {

    static class BusinessCheckedException extends Exception {
        private final String code;
        private final String data;
        private final String correlationId;

        public BusinessCheckedException(String message, String code, String data, String correlationId, Throwable cause) {
            super(message, cause);
            this.code = code;
            this.data = data;
            this.correlationId = correlationId;
        }

        public String code() { return code; }
        public String data() { return data; }
        public String correlationId() { return correlationId; }
    }

 
    static class BusinessRuntimeException extends RuntimeException {
        private final String code;
        private final String data;
        private final String correlationId;

        public BusinessRuntimeException(String message, String code, String data, String correlationId, Throwable cause) {
            super(message, cause);
            this.code = code;
            this.data = data;
            this.correlationId = correlationId;
        }

        public String code() { return code; }
        public String data() { return data; }
        public String correlationId() { return correlationId; }
    }


    static class Log {
        private static final Logger logger = Logger.getLogger("app");

        static void initFileLogging(String logFile) {
            try {
                logger.setUseParentHandlers(false);
                logger.setLevel(Level.FINE); 

                ConsoleHandler console = new ConsoleHandler();
                console.setLevel(Level.INFO);
                console.setFormatter(new SimpleLineFormatter());


                FileHandler file = new FileHandler(logFile, true);
                file.setLevel(Level.FINE);
                file.setEncoding(StandardCharsets.UTF_8.name());
                file.setFormatter(new SimpleLineFormatter());


                for (Handler h : logger.getHandlers()) logger.removeHandler(h);

                logger.addHandler(console);
                logger.addHandler(file);

            } catch (IOException e) {
                throw new RuntimeException("Не удалось настроить логирование в файл: " + e.getMessage(), e);
            }
        }

        static Logger get() { return logger; }
    }


    static class SimpleLineFormatter extends Formatter {
        @Override
        public String format(LogRecord r) {
            String corrId = (r.getParameters() != null && r.getParameters().length > 0)
                    ? String.valueOf(r.getParameters()[0]) : "-";
            StringBuilder sb = new StringBuilder();
            sb.append(Instant.ofEpochMilli(r.getMillis()))
              .append(" | ").append(r.getLevel().getName())
              .append(" | corr=").append(corrId)
              .append(" | ").append(r.getMessage());
            if (r.getThrown() != null) {
                sb.append(" | ex=").append(r.getThrown().getClass().getSimpleName())
                  .append(": ").append(r.getThrown().getMessage());
            }
            sb.append("\n");
            return sb.toString();
        }
    }


    static String readFirstLineSafe(String filePath, String correlationId) throws BusinessCheckedException {
        Logger log = Log.get();
        log.fine("Opening file: " + filePath);

        try (BufferedReader br = new BufferedReader(
                new InputStreamReader(new FileInputStream(filePath), StandardCharsets.UTF_8))) {

            String line = br.readLine();
            if (line == null) {
                throw new BusinessCheckedException(
                        "Файл порожній",
                        "FILE_EMPTY",
                        "path=" + filePath,
                        correlationId,
                        null
                );
            }
            return line;

        } catch (FileNotFoundException e) {
            throw new BusinessCheckedException(
                    "Файл не знайдено",
                    "FILE_NOT_FOUND",
                    "path=" + filePath,
                    correlationId,
                    e
            );
        } catch (IOException e) {
            throw new BusinessCheckedException(
                    "Помилка читання файлу",
                    "FILE_IO_ERROR",
                    "path=" + filePath,
                    correlationId,
                    e
            );
        }
    }

    static class Retry {
        static <T> T executeWithRetry(CheckedSupplier<T> action,
                                      int maxAttempts,
                                      long delayMs,
                                      String correlationId) throws BusinessCheckedException {

            Logger log = Log.get();
            if (maxAttempts <= 0) throw new IllegalArgumentException("maxAttempts must be > 0");

            BusinessCheckedException last = null;

            for (int attempt = 1; attempt <= maxAttempts; attempt++) {
                try {
                    log.log(Level.INFO, "Attempt " + attempt + "/" + maxAttempts, new Object[]{correlationId});
                    return action.get();

                } catch (BusinessCheckedException e) {
                    last = e;
                    log.log(Level.WARNING, "Checked failure: " + e.code() + " | " + e.getMessage(),
                            new Object[]{correlationId});
                    if (attempt < maxAttempts) sleep(delayMs);
                }
            }


            throw last;
        }

        private static void sleep(long ms) throws BusinessCheckedException {
            try {
                Thread.sleep(ms);
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                throw new BusinessCheckedException(
                        "Перервано під час паузи retry",
                        "RETRY_INTERRUPTED",
                        "sleepMs=" + ms,
                        "-", 
                        ie
                );
            }
        }
    }

    @FunctionalInterface
    interface CheckedSupplier<T> {
        T get() throws BusinessCheckedException;
    }


    static void scenario(String correlationId) {
        Logger log = Log.get();


        Random rnd = new Random();

        try {

            String result = Retry.executeWithRetry(() -> {

                if (rnd.nextBoolean()) {
                    throw new BusinessCheckedException(
                            "Тимчасова помилка сервісу",
                            "SERVICE_TEMP",
                            "endpoint=/api/demo",
                            correlationId,
                            null
                    );
                }
                return "OK_FROM_SERVICE";
            }, 3, 500, correlationId);

            log.log(Level.INFO, "Service result: " + result, new Object[]{correlationId});


            String line = readFirstLineSafe("input.txt", correlationId);
            log.log(Level.INFO, "First line from file: " + line, new Object[]{correlationId});


            if (line.contains("CRASH")) {
                throw new BusinessRuntimeException(
                        "Невалідні дані призвели до аварії",
                        "BAD_DATA",
                        "line=" + line,
                        correlationId,
                        null
                );
            }

            System.out.println("Користувачу: Операція успішна ✅ (corr=" + correlationId + ")");

        } catch (BusinessCheckedException e) {

            log.log(Level.SEVERE, "Operation failed (checked): " + e.code() + " | " + e.getMessage(),
                    new Object[]{correlationId});
            System.out.println("Користувачу: Сталася помилка, спробуйте пізніше. Код: "
                    + e.code() + " (corr=" + correlationId + ")");

        } catch (BusinessRuntimeException e) {

            log.log(Level.SEVERE, "Operation failed (runtime): " + e.code() + " | " + e.getMessage(),
                    new Object[]{correlationId});
            System.out.println("Користувачу: Сталася критична помилка. Зверніться до підтримки. (corr="
                    + correlationId + ")");
        } catch (Exception e) {

            log.log(Level.SEVERE, "Unexpected failure: " + e.getMessage(), new Object[]{correlationId});
            System.out.println("Користувачу: Невідома помилка. (corr=" + correlationId + ")");
        }
    }

    static void conclusions() {
        System.out.println("\nВИСНОВКИ:");
        System.out.println("- Checked exception використано для очікуваних помилок (тимчасовий збій, файл).");
        System.out.println("- Unchecked exception показує критичні помилки (некоректні дані/логіка).");
        System.out.println("- try-with-resources гарантує закриття файлу навіть при помилці.");
        System.out.println("- Логи пишуться у файл з рівнями та correlationId для трасування запиту.");
        System.out.println("- Retry з паузою зменшує кількість фейлів при тимчасових збоях, поведінка фіксується в логах.");
    }

    public static void main(String[] args) {
 
        Log.initFileLogging("app.log");

  
        String correlationId = UUID.randomUUID().toString();

        scenario(correlationId);
        conclusions();

        System.out.println("\nЛог-файл: app.log");
        System.out.println("Порада: створи input.txt поряд із програмою. Якщо хочеш зімітувати runtime-помилку — впиши рядок з 'CRASH'.");
    }
}
