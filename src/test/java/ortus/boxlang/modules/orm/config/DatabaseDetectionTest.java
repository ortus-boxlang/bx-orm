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

import static com.google.common.truth.Truth.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.sql.DatabaseMetaData;
import java.sql.SQLException;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * BLMODULES-338: {@link DatabaseDetection} reads the database from the connection's metadata, and declares it to
 * Hibernate only for MariaDB behind the MySQL driver or a driver that cannot list its reserved words.
 */
@DisplayName( "DatabaseDetection declares the database only when Hibernate cannot detect it" )
public class DatabaseDetectionTest {

	/**
	 * Build a mocked connection metadata for a database.
	 *
	 * @param product      The product name the driver reports.
	 * @param version      The product version the driver reports.
	 * @param major        The major version.
	 * @param minor        The minor version.
	 * @param keywordsFail True when {@code getSQLKeywords()} should throw, as MySQL Connector/J does against MariaDB.
	 *
	 * @return The mocked metadata.
	 *
	 * @throws SQLException Never; declared because the mocked methods declare it.
	 */
	private static DatabaseMetaData metadata( String product, String version, int major, int minor, boolean keywordsFail ) throws SQLException {
		DatabaseMetaData metadata = mock( DatabaseMetaData.class );
		when( metadata.getDatabaseProductName() ).thenReturn( product );
		when( metadata.getDatabaseProductVersion() ).thenReturn( version );
		when( metadata.getDatabaseMajorVersion() ).thenReturn( major );
		when( metadata.getDatabaseMinorVersion() ).thenReturn( minor );
		if ( keywordsFail ) {
			when( metadata.getSQLKeywords() ).thenThrow( new SQLException( "Unknown column 'RESERVED' in 'WHERE'" ) );
		} else {
			when( metadata.getSQLKeywords() ).thenReturn( "" );
		}
		return metadata;
	}

	/**
	 * MariaDB reported as MySQL is declared as MariaDB, whether or not the keywords call works.
	 *
	 * @throws SQLException Never; declared because the mocked methods declare it.
	 */
	@Test
	@DisplayName( "MariaDB through the MySQL driver is declared as MariaDB" )
	public void testMariaDBThroughMySQLDriver() throws SQLException {
		DatabaseDetection.Database database = DatabaseDetection.detect( metadata( "MySQL", "12.3.4-MariaDB-ubu2404", 12, 3, true ) );
		assertThat( database.name() ).isEqualTo( "MariaDB" );
		assertThat( database.major() ).isEqualTo( 12 );
		assertThat( database.minor() ).isEqualTo( 3 );
		// Even when the keywords call works, the MySQL driver would make Hibernate pick the MySQL dialect.
		assertThat( DatabaseDetection.detect( metadata( "MySQL", "11.4.2-MariaDB", 11, 4, false ) ).name() ).isEqualTo( "MariaDB" );
	}

	/**
	 * A database Hibernate detects on its own is not declared, so detection returns null.
	 *
	 * @throws SQLException Never; declared because the mocked methods declare it.
	 */
	@Test
	@DisplayName( "databases Hibernate detects are left alone" )
	public void testLeftAlone() throws SQLException {
		assertThat( DatabaseDetection.detect( metadata( "MySQL", "8.0.36", 8, 0, false ) ) ).isNull();
		assertThat( DatabaseDetection.detect( metadata( "MariaDB", "11.4.2-MariaDB", 11, 4, false ) ) ).isNull();
	}

	/**
	 * A driver whose keywords call fails is declared under the product name it reports.
	 *
	 * @throws SQLException Never; declared because the mocked methods declare it.
	 */
	@Test
	@DisplayName( "a driver whose keywords call fails is declared by its product name" )
	public void testKeywordsFailure() throws SQLException {
		assertThat( DatabaseDetection.detect( metadata( "PostgreSQL", "16.2", 16, 2, true ) ).name() ).isEqualTo( "PostgreSQL" );
	}
}
