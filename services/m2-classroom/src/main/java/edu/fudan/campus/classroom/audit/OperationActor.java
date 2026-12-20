package edu.fudan.campus.classroom.audit;

/** Trusted server context only; never deserialize a client-supplied operator as authority. */
public record OperationActor(Kind kind, Long userId) {
    public OperationActor {
        if (kind == null || (kind == Kind.USER ? userId == null || userId <= 0 : userId != null)) {
            throw new IllegalArgumentException("Invalid operation actor");
        }
    }

    public static OperationActor user(long id) { return new OperationActor(Kind.USER, id); }
    public static OperationActor system() { return new OperationActor(Kind.SYSTEM, null); }
    public static OperationActor anonymous() { return new OperationActor(Kind.ANONYMOUS, null); }
    public String operatorId() { return kind == Kind.USER ? userId.toString() : kind.name(); }
    public enum Kind { USER, SYSTEM, ANONYMOUS }
}
