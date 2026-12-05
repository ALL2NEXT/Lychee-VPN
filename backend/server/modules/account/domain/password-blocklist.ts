// Whole-password matches for common sequences and service-specific guesses.
export const blockedPasswords = new Set([
  "123456789012345", "1234567890123456", "12345678901234567", "12345678901234567890",
  "98765432109876543210", "0123456789012345", "1234567812345678", "123451234512345",
  "123123123123123", "111222333444555", "1122334455667788", "123456789123456789",
  "1234567890qwerty", "qwertyuiopasdfghjkl", "qwertyuiopasdfghjklzxcvbnm", "qwerty123456789",
  "abcdefghijklmnopqrstuvwxyz", "abcdefghijklmnop", "asdfghjkl123456", "zxcvbnm123456789",
  "iloveyouiloveyou", "passwordpassword", "password12345678", "password123456789",
  "password1234567890", "mypassword12345", "p@ssw0rd12345678", "letmein123456789",
  "correcthorsebatterystaple", "changemechangeme", "adminadminadmin", "admin1234567890",
  "lycheevpn123456", "lycheevpnpassword", "lycheeadministrator", "lycheevpnlycheevpn",
]);
