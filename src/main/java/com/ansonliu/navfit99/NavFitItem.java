package com.ansonliu.navfit99;

import java.lang.*;
import java.io.*;
import java.util.*;
import java.sql.*;

import org.json.simple.*;

public class NavFitItem implements JSONAware {
	public Map<String, Object> valueMap = new HashMap<String, Object>();

	//Stringify all date objects to create valid json
	public Map<String, Object> createFixedMap() {
		Map fixedMap = new HashMap();
		for (Map.Entry<String, Object> entry : valueMap.entrySet()) {
	    String key = entry.getKey();
	    Object value = entry.getValue();
    	
    	try {
		    if (Class.forName("java.util.Date").isInstance(value)) {
		    	fixedMap.put(key, value.toString());
		    } else {
		    	fixedMap.put(key, value);
		    }
		  } catch (ClassNotFoundException ex) {
		  }
		} 
		return fixedMap;
	}

	@Override
	public String toJSONString() {
		org.json.simple.JSONObject obj = new org.json.simple.JSONObject();
		obj.put("valueMap", createFixedMap());
		StringWriter jsonString = new StringWriter();
		try {
			obj.writeJSONString(jsonString);
		} catch (IOException ex) {
		}
		return jsonString.toString();
	}

	public void insertItemIntoDB(Connection connection, String tableName, String[] columnNames) throws SQLException {
		StringJoiner columns = new StringJoiner(", ");
		StringJoiner placeholders = new StringJoiner(", ");
		List<Object> values = new ArrayList<>();
		for (String column : columnNames) {
			Object value = valueMap.get(column);
			if (value != null) {
				columns.add("[" + column + "]");
				placeholders.add("?");
				values.add(value);
			}
		}

		String sql = "INSERT INTO [" + tableName + "] (" + columns + ") VALUES (" + placeholders + ")";
		try (PreparedStatement statement = connection.prepareStatement(sql)) {
			for (int i = 0; i < values.size(); i++) {
				statement.setObject(i + 1, values.get(i));
			}
			statement.executeUpdate();
		}
	}

	//Read SQL ResultSet into HashMap valueMap
	public void loadDataFromResultSet(ResultSet rs, String[] columnNames) {
		for (int columnNameIter = 0; columnNameIter < columnNames.length; columnNameIter++) {
			String targetColumnName = columnNames[columnNameIter];
			//System.out.println(rs.findColumn(targetColumnName));
			//System.out.println(rs.getObject(targetFolder.columnNames[columnNameIter]).getClass());
			Object targetObject;
			try {
				targetObject = rs.getObject(targetColumnName);
			} catch (SQLException ex) {
				targetObject = null;
			}
			this.valueMap.put(targetColumnName, targetObject);
		}
	}

	public void loadDataFromJSONObject(JSONObject obj, String[] columnNames) {
		for (String key : columnNames) {
			if (obj.containsKey(key))
				this.valueMap.put(key, obj.get(key));
			else
				System.out.println(this.getClass() + " Init data from JSONObject missing key " + key);
		}
	}

}
