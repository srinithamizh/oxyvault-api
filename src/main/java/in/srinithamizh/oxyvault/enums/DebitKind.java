package in.srinithamizh.oxyvault.enums;

public enum DebitKind {
    DEBIT, RD, FD, CHIT, MF, SIP;

    public boolean fixedContribution() {
        return this == RD || this == SIP;
    }

    public boolean actualReceipt() {
        return this == CHIT || this == MF || this == SIP;
    }

    public String label() {
        return this == CHIT ? "Savings Scheme" : name();
    }
}
