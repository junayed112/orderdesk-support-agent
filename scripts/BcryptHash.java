import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

/**
 * Prints the BCrypt hash of a password read from the console (not echoed), for APPROVERS_JSON
 * (U6 / F16). Run through scripts/bcrypt-hash.sh or .ps1; the password never appears in a file or
 * in the shell history.
 */
public class BcryptHash {
  public static void main(String[] args) {
    char[] password;
    if (System.console() != null) {
      password = System.console().readPassword("Approver password: ");
    } else {
      try {
        String line = new java.io.BufferedReader(new java.io.InputStreamReader(System.in)).readLine();
        password = line == null ? new char[0] : line.toCharArray();
      } catch (java.io.IOException e) {
        throw new IllegalStateException(e);
      }
    }
    if (password == null || password.length < 12) {
      System.err.println("Use a password of at least 12 characters.");
      System.exit(1);
    }
    System.out.println(new BCryptPasswordEncoder(12).encode(new String(password)));
    java.util.Arrays.fill(password, ' ');
  }
}
