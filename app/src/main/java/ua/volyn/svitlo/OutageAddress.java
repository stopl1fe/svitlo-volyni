package ua.volyn.svitlo;

import android.content.Intent;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import java.util.regex.Pattern;

final class OutageAddress {
    private static final Pattern PLACE_PREFIX = Pattern.compile(
            "^(?:місто|м\\.|село|с\\.|селище|смт\\.?)\\s+", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern STREET_PREFIX = Pattern.compile(
            "^(?:вулиця|вул\\.|проспект|просп\\.|провулок|пров\\.|площа|пл\\.|мікрорайон|мкр\\.?)\\s+",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    final String city;
    final String street;
    final String house;

    private OutageAddress(String city, String street, String house) {
        this.city = city;
        this.street = street;
        this.house = house;
    }

    static OutageAddress of(String city, String street, String house) {
        if (city == null || street == null || house == null) return null;
        city = cleanCity(city);
        street = cleanStreet(street);
        house = AddressDirectory.houseKey(house.trim());
        return city.isEmpty() || street.isEmpty() || house.isEmpty()
                ? null : new OutageAddress(city, street, house);
    }

    static OutageAddress from(Intent data) {
        return of(data.getStringExtra("city"), data.getStringExtra("street"), data.getStringExtra("house"));
    }

    Intent putInto(Intent intent) {
        return intent.putExtra("city", city).putExtra("street", street).putExtra("house", house);
    }

    String label() {
        return city + ", " + street + ", " + house;
    }

    String key() {
        return AddressDirectory.placeKey(city) + "\n" + AddressDirectory.placeKey(street) + "\n" + house;
    }

    String id() {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(key().getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
        } catch (NoSuchAlgorithmException error) {
            throw new AssertionError(error);
        }
    }

    static String cleanCity(String name) {
        return PLACE_PREFIX.matcher(name.trim()).replaceFirst("").trim();
    }

    static String cleanStreet(String name) {
        return STREET_PREFIX.matcher(name.trim()).replaceFirst("").trim();
    }
}
