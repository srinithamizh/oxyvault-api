package in.srinithamizh.oxyvault.crypto;

import org.hibernate.boot.model.naming.Identifier;
import org.hibernate.boot.model.naming.PhysicalNamingStrategySnakeCaseImpl;
import org.hibernate.engine.jdbc.env.spi.JdbcEnvironment;

/** Keep the original indexed column and its unique constraint in place. */
final class VaultNaming extends PhysicalNamingStrategySnakeCaseImpl {
    @Override
    public Identifier toPhysicalColumnName(Identifier name, JdbcEnvironment environment) {
        var column = super.toPhysicalColumnName(name, environment);
        return column != null && "email_lookup".equals(column.getText()) ? Identifier.toIdentifier("email_index") : column;
    }
}
