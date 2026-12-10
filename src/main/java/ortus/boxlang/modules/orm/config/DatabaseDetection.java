/**
 * [BoxLang]
 *
 * Copyright [2023] [Ortus Solutions, Corp]
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package ortus.boxlang.modules.orm.config;

import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.SQLException;

import org.hibernate.cfg.AvailableSettings;
import org.hibernate.cfg.Configuration;
import org.hibernate.engine.jdbc.connections.spi.ConnectionProvider;

import ortus.boxlang.runtime.logging.BoxLangLogger;

/**
 * Tells Hibernate which database it talks to when no dialect is configured and Hibernate cannot work it out itself.
 * <p>
 * With no dialect, Hibernate 7 chooses one from the connection's JDBC metadata, reading the database's reserved words
 * ({@link DatabaseMetaData#getSQLKeywords()}) along the way. Two cases go wrong:
 * <ul>
 * <li>MariaDB through the MySQL driver (bx-mysql): MySQL Connector/J reports the product as {@code MySQL} and reads
 * {@code information_schema.KEYWORDS.RESERVED}, a column MariaDB does not have. The read fails and the application does
 * not start; were it to work, Hibernate would still pick the MySQL dialect. The server version names MariaDB
 * ({@code 12.3.4-MariaDB-...}).</li>
 * <li>Any driver whose {@code getSQLKeywords()} fails: Hibernate then has no metadata at all.</li>
 * </ul>
 * In those cases the database name and version are passed to Hibernate as settings, which selects the dialect the same
 * way an explicit {@code dialect} setting does (without JDBC metadata on boot). Every other database is left to
 * Hibernate's own detection.
 */
public final class DatabaseDetection {

	/**
	 * The database to declare to Hibernate.
	 *
	 * @param name    The product name Hibernate's dialect resolution matches on.
	 * @param version The full product version.
	 * @param major   The major version.
	 * @param minor   The minor version.
	 */
	record Database( String name, String version, int major, int minor ) {
	}

	/**
	 * Not instantiable: every method is static.
	 */
	private DatabaseDetection() {
	}

	/**
	 * Read the database from a connection's metadata, when Hibernate cannot.
	 *
	 * @param metadata The connection's metadata.
	 *
	 * @return The database to declare, or null when Hibernate's own detection works.
	 *
	 * @throws SQLException When the product name or version cannot be read.
	 */
	static Database detect( DatabaseMetaData metadata ) throws SQLException {
		String	product			= metadata.getDatabaseProductName();
		String	version			= metadata.getDatabaseProductVersion();
		boolean	mariaDBAsMySQL	= "MySQL".equalsIgnoreCase( product ) && version != null && version.contains( "MariaDB" );
		if ( !mariaDBAsMySQL && keywordsReadable( metadata ) ) {
			return null;
		}
		return new Database( mariaDBAsMySQL ? "MariaDB" : product, version, metadata.getDatabaseMajorVersion(), metadata.getDatabaseMinorVersion() );
	}

	/**
	 * Whether the driver can list the database's reserved words, which Hibernate reads while it chooses a dialect.
	 *
	 * @param metadata The connection's metadata.
	 *
	 * @return True when {@link DatabaseMetaData#getSQLKeywords()} works.
	 */
	private static boolean keywordsReadable( DatabaseMetaData metadata ) {
		try {
			metadata.getSQLKeywords();
			return true;
		} catch ( SQLException e ) {
			return false;
		}
	}

	/**
	 * When the configuration has no dialect and no database name, check the database once and declare it to Hibernate if
	 * Hibernate cannot detect it. A failure to check leaves the configuration as it is, so Hibernate reports its own
	 * error.
	 *
	 * @param configuration The Hibernate configuration.
	 * @param connections   The connection provider the session factory will use.
	 * @param logger        The ORM logger.
	 */
	public static void apply( Configuration configuration, ConnectionProvider connections, BoxLangLogger logger ) {
		if ( isSet( configuration, AvailableSettings.DIALECT ) || isSet( configuration, AvailableSettings.JAKARTA_HBM2DDL_DB_NAME ) ) {
			return;
		}
		Connection connection = null;
		try {
			connection = connections.getConnection();
			Database database = detect( connection.getMetaData() );
			if ( database == null ) {
				return;
			}
			configuration.setProperty( AvailableSettings.JAKARTA_HBM2DDL_DB_NAME, database.name() );
			if ( database.version() != null ) {
				configuration.setProperty( AvailableSettings.JAKARTA_HBM2DDL_DB_VERSION, database.version() );
			}
			configuration.setProperty( AvailableSettings.JAKARTA_HBM2DDL_DB_MAJOR_VERSION, String.valueOf( database.major() ) );
			configuration.setProperty( AvailableSettings.JAKARTA_HBM2DDL_DB_MINOR_VERSION, String.valueOf( database.minor() ) );
			configuration.setProperty( AvailableSettings.ALLOW_METADATA_ON_BOOT, "disallow" );
			logger.info( "ORM: detected {} {}.{} from the connection; set ormSettings.dialect to choose the dialect yourself.", database.name(),
			    database.major(), database.minor() );
		} catch ( SQLException | RuntimeException e ) {
			logger.debug( "ORM: could not check the database before boot; Hibernate will detect it.", e );
		} finally {
			if ( connection != null ) {
				try {
					connections.closeConnection( connection );
				} catch ( SQLException e ) {
					logger.debug( "ORM: could not release the connection used to check the database.", e );
				}
			}
		}
	}

	/**
	 * Whether a setting has a value on the configuration, ignoring blank values.
	 *
	 * @param configuration The Hibernate configuration.
	 * @param setting       The setting name, such as {@link AvailableSettings#DIALECT}.
	 *
	 * @return True when the setting is present and not blank.
	 */
	private static boolean isSet( Configuration configuration, String setting ) {
		String value = configuration.getProperty( setting );
		return value != null && !value.isBlank();
	}
}
