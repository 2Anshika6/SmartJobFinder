package com.jobfinder.auth;

/** Deliberately the same message for "no such email" and "wrong password" — telling them apart lets an
 *  attacker enumerate registered emails. */
public class InvalidCredentialsException extends RuntimeException {
    public InvalidCredentialsException() {
        super("Invalid email or password");
    }
}
